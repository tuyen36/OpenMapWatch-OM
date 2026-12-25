package com.tuyen36.openmapwatch.bb;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;

import javax.bluetooth.DiscoveryAgent;
import javax.bluetooth.LocalDevice;
import javax.bluetooth.RemoteDevice;
import javax.bluetooth.ServiceRecord;
import javax.microedition.io.Connection;
import javax.microedition.io.Connector;
import javax.microedition.io.StreamConnection;
import javax.microedition.lcdui.Image;

/**
 * Luồng nền: tìm service SPP trên Android, mở RFCOMM, đọc frame OMW1
 * (HUD + JPEG), giải mã ảnh và đẩy sang MapCanvas. Tự kết nối lại khi mất kết nối.
 */
public class CompanionConnection implements Runnable {

    private static final int MAX_TEXT_BYTES = 1024;
    private static final int MAX_JPEG_BYTES = 512 * 1024;
    private static final int WATCHDOG_TIMEOUT_MS = 15000;

    private final String mac;
    private final MapCanvas canvas;

    private volatile boolean running = true;
    private volatile StreamConnection connection;
    private volatile long lastFrameAt;
    private Thread thread;

    public CompanionConnection(String mac, MapCanvas canvas) {
        this.mac = mac;
        this.canvas = canvas;
    }

    public void start() {
        running = true;
        thread = new Thread(this, "omw-bt");
        thread.start();
    }

    public void stop() {
        running = false;
        closeConnection();
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
        }
    }

    private void closeConnection() {
        StreamConnection c = connection;
        connection = null;
        closeQuietly(c);
    }

    public void run() {
        boolean firstAttempt = true;
        while (running) {
            if (firstAttempt) {
                canvas.setStatus("Đang kết nối " + mac + "...");
                firstAttempt = false;
            }
            boolean powerOn = false;
            try {
                powerOn = LocalDevice.isPowerOn();
            } catch (Exception e) {
                // Không đọc được trạng thái Bluetooth.
            }
            if (!powerOn) {
                canvas.setDisconnected("Bluetooth đang tắt — hãy bật Bluetooth");
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException e) {
                    break;
                }
                continue;
            }
            StreamConnection conn = null;
            boolean wasConnected = false;
            try {
                conn = openConnection();
                if (conn == null) {
                    throw new IOException("Không mở được kết nối");
                }
                if (!running) {
                    closeQuietly(conn);
                    break;
                }
                connection = conn;
                lastFrameAt = System.currentTimeMillis();
                wasConnected = true;
                canvas.setConnected(true);
                startWatchdog(conn);
                DataInputStream in = new DataInputStream(conn.openInputStream());
                readLoop(in);
            } catch (Exception e) {
                // Mất kết nối, lỗi frame hoặc Bluetooth tắt.
            } finally {
                if (connection == conn) {
                    connection = null;
                }
                closeQuietly(conn);
            }
            if (!running) {
                break;
            }
            canvas.setDisconnected(wasConnected
                    ? "Mất kết nối — đang thử lại..."
                    : "Không kết nối được — đang thử lại...");
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private StreamConnection openConnection() {
        if (!LocalDevice.isPowerOn()) {
            return null;
        }
        RemoteDevice device = findRemoteDevice(mac);
        if (device != null) {
            ServiceRecord record = SppSearch.findService(device);
            if (record != null) {
                int[] modes = new int[] {
                    ServiceRecord.AUTHENTICATE_ENCRYPT,
                    ServiceRecord.AUTHENTICATE_NOENCRYPT,
                    ServiceRecord.NOAUTHENTICATE_NOENCRYPT
                };
                for (int i = 0; i < modes.length && running; i++) {
                    String url = null;
                    try {
                        url = record.getConnectionURL(modes[i], false);
                    } catch (Exception e) {
                        // Thử chế độ bảo mật kế tiếp.
                    }
                    if (url != null) {
                        StreamConnection c = tryOpen(url);
                        if (c != null) {
                            return c;
                        }
                    }
                }
            }
        }
        // Fallback: kênh RFCOMM trực tiếp nếu SDP thất bại.
        for (int channel = 1; channel <= 3 && running; channel++) {
            StreamConnection c = tryOpen(directUrl(channel, true));
            if (c != null) {
                return c;
            }
        }
        for (int channel = 1; channel <= 3 && running; channel++) {
            StreamConnection c = tryOpen(directUrl(channel, false));
            if (c != null) {
                return c;
            }
        }
        return null;
    }

    private String directUrl(int channel, boolean secure) {
        StringBuffer sb = new StringBuffer("btspp://");
        sb.append(mac);
        sb.append(':');
        sb.append(channel);
        if (secure) {
            sb.append(";authenticate=true;encrypt=true;master=false");
        } else {
            sb.append(";authenticate=false;encrypt=false;master=false");
        }
        return sb.toString();
    }

    private StreamConnection tryOpen(String url) {
        if (!running) {
            return null;
        }
        try {
            Connection c = Connector.open(url);
            if (c instanceof StreamConnection) {
                return (StreamConnection) c;
            }
            try {
                c.close();
            } catch (Exception e) {
                // Bỏ qua.
            }
        } catch (Exception e) {
            // Thử URL kế tiếp.
        }
        return null;
    }

    private RemoteDevice findRemoteDevice(String address) {
        try {
            LocalDevice local = LocalDevice.getLocalDevice();
            DiscoveryAgent agent = local.getDiscoveryAgent();
            RemoteDevice d = findIn(agent.retrieveDevices(DiscoveryAgent.PREKNOWN), address);
            if (d != null) {
                return d;
            }
            d = findIn(agent.retrieveDevices(DiscoveryAgent.CACHED), address);
            if (d != null) {
                return d;
            }
        } catch (Exception e) {
            // Thử tạo RemoteDevice từ MAC.
        }
        try {
            return new MacRemoteDevice(address);
        } catch (Exception e) {
            return null;
        }
    }

    private static RemoteDevice findIn(RemoteDevice[] devices, String address) {
        if (devices == null) {
            return null;
        }
        for (int i = 0; i < devices.length; i++) {
            if (devices[i] != null && address.equalsIgnoreCase(devices[i].getBluetoothAddress())) {
                return devices[i];
            }
        }
        return null;
    }

    private void startWatchdog(final StreamConnection conn) {
        Thread watchdog = new Thread(new Runnable() {
            public void run() {
                while (running && connection == conn) {
                    try {
                        Thread.sleep(5000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (connection == conn
                            && System.currentTimeMillis() - lastFrameAt > WATCHDOG_TIMEOUT_MS) {
                        closeQuietly(conn);
                        return;
                    }
                }
            }
        }, "omw-bt-watch");
        watchdog.start();
    }

    private void readLoop(DataInputStream in) throws IOException {
        byte[] magic = new byte[4];
        while (running) {
            in.readFully(magic);
            if (magic[0] != 'O' || magic[1] != 'M' || magic[2] != 'W' || magic[3] != '1') {
                throw new IOException("Sai định dạng frame");
            }
            int insLen = in.readInt();
            int detLen = in.readInt();
            int ftrLen = in.readInt();
            int jpegLen = in.readInt();
            if (insLen < 0 || insLen > MAX_TEXT_BYTES
                    || detLen < 0 || detLen > MAX_TEXT_BYTES
                    || ftrLen < 0 || ftrLen > MAX_TEXT_BYTES
                    || jpegLen < 0 || jpegLen > MAX_JPEG_BYTES) {
                throw new IOException("Độ dài frame không hợp lệ");
            }
            String ins = readText(in, insLen);
            String det = readText(in, detLen);
            String ftr = readText(in, ftrLen);
            Image image = null;
            if (jpegLen > 0) {
                byte[] jpeg = new byte[jpegLen];
                in.readFully(jpeg);
                try {
                    image = Image.createImage(jpeg, 0, jpegLen);
                } catch (Exception e) {
                    // Ảnh lỗi: giữ ảnh cũ, vẫn cập nhật HUD.
                }
            }
            lastFrameAt = System.currentTimeMillis();
            canvas.updateFrame(ins, det, ftr, image);
        }
    }

    private static String readText(DataInputStream in, int len) throws IOException {
        if (len == 0) {
            return "";
        }
        byte[] data = new byte[len];
        in.readFully(data);
        try {
            return new String(data, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return new String(data);
        }
    }

    private static void closeQuietly(StreamConnection c) {
        if (c != null) {
            try {
                c.close();
            } catch (Exception e) {
                // Bỏ qua.
            }
        }
    }
}
