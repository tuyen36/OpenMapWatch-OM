package com.tuyen36.openmapwatch.bb;

import java.util.Vector;

import javax.bluetooth.BluetoothStateException;
import javax.bluetooth.DeviceClass;
import javax.bluetooth.DiscoveryAgent;
import javax.bluetooth.DiscoveryListener;
import javax.bluetooth.LocalDevice;
import javax.bluetooth.RemoteDevice;
import javax.bluetooth.ServiceRecord;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.List;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.midlet.MIDlet;
import javax.microedition.midlet.MIDletStateChangeException;
import javax.microedition.rms.RecordStore;

/**
 * OpenMapWatch BB — MIDlet cho BlackBerry 9800 (MIDP 2.0 / CLDC 1.1).
 * Nhận ảnh bản đồ JPEG + HUD dẫn đường từ app Android qua Bluetooth SPP (JSR-82),
 * không cần Wi-Fi, 3G hay trình duyệt.
 */
public class OpenMapWatchBB extends MIDlet implements CommandListener, DiscoveryListener {

    private static final String RECORD_STORE = "omw_bb";

    private Display display;
    private boolean initialized;
    private String savedMac = "";

    private List deviceList;
    private TextBox macBox;
    private MapCanvas mapCanvas;
    private CompanionConnection connection;

    private final Vector deviceAddresses = new Vector();
    private volatile boolean inquiryRunning;

    private final Command selectCommand = new Command("Chọn", Command.OK, 1);
    private final Command scanCommand = new Command("Quét lại", Command.SCREEN, 2);
    private final Command inquiryCommand = new Command("Tìm mới", Command.SCREEN, 3);
    private final Command manualCommand = new Command("Nhập MAC", Command.SCREEN, 4);
    private final Command exitCommand = new Command("Thoát", Command.EXIT, 5);

    private final Command changeDeviceCommand = new Command("Đổi thiết bị", Command.SCREEN, 1);
    private final Command reconnectCommand = new Command("Kết nối lại", Command.SCREEN, 2);

    private final Command okMacCommand = new Command("Kết nối", Command.OK, 1);
    private final Command cancelMacCommand = new Command("Hủy", Command.CANCEL, 2);

    protected void startApp() throws MIDletStateChangeException {
        if (display == null) {
            display = Display.getDisplay(this);
        }
        if (!initialized) {
            initialized = true;
            createMapCanvas();
            savedMac = loadMac();
            if (savedMac.length() > 0) {
                showMap(savedMac);
            } else {
                showDeviceList();
            }
            return;
        }
        Displayable current = display.getCurrent();
        if (current == mapCanvas && savedMac.length() > 0) {
            startConnection(savedMac);
        } else if (current == deviceList) {
            loadKnownDevices();
        }
    }

    protected void pauseApp() {
        stopConnection();
        cancelInquiry();
    }

    protected void destroyApp(boolean unconditional) throws MIDletStateChangeException {
        stopConnection();
        cancelInquiry();
    }

    private void exitApp() {
        stopConnection();
        cancelInquiry();
        notifyDestroyed();
    }

    private void createMapCanvas() {
        mapCanvas = new MapCanvas();
        mapCanvas.addCommand(changeDeviceCommand);
        mapCanvas.addCommand(reconnectCommand);
        mapCanvas.addCommand(exitCommand);
        mapCanvas.setCommandListener(this);
    }

    private void showMap(String mac) {
        savedMac = mac;
        saveMac(mac);
        display.setCurrent(mapCanvas);
        startConnection(mac);
    }

    private void startConnection(String mac) {
        stopConnection();
        connection = new CompanionConnection(mac, mapCanvas);
        connection.start();
    }

    private void stopConnection() {
        CompanionConnection c = connection;
        connection = null;
        if (c != null) {
            c.stop();
        }
    }

    private void showDeviceList() {
        stopConnection();
        if (deviceList == null) {
            deviceList = new List("Chọn điện thoại Android", List.IMPLICIT);
            deviceList.addCommand(selectCommand);
            deviceList.addCommand(scanCommand);
            deviceList.addCommand(inquiryCommand);
            deviceList.addCommand(manualCommand);
            deviceList.addCommand(exitCommand);
            deviceList.setSelectCommand(selectCommand);
            deviceList.setCommandListener(this);
        }
        loadKnownDevices();
        display.setCurrent(deviceList);
    }

    private void loadKnownDevices() {
        if (deviceList == null) {
            return;
        }
        deviceList.deleteAll();
        deviceAddresses.removeAllElements();
        try {
            LocalDevice local = LocalDevice.getLocalDevice();
            DiscoveryAgent agent = local.getDiscoveryAgent();
            addDevices(agent.retrieveDevices(DiscoveryAgent.PREKNOWN));
            addDevices(agent.retrieveDevices(DiscoveryAgent.CACHED));
        } catch (BluetoothStateException e) {
            deviceList.setTitle("Bluetooth đang tắt");
            return;
        } catch (Exception e) {
            // Bỏ qua lỗi liệt kê thiết bị đã biết.
        }
        if (deviceList.size() == 0) {
            deviceList.setTitle("Chưa có thiết bị — bấm Tìm mới");
        } else {
            deviceList.setTitle("Chọn điện thoại Android");
            int savedIndex = deviceAddresses.indexOf(savedMac);
            if (savedIndex >= 0) {
                deviceList.setSelectedIndex(savedIndex, true);
            }
        }
    }

    private void addDevices(RemoteDevice[] devices) {
        if (devices == null || deviceList == null) {
            return;
        }
        for (int i = 0; i < devices.length; i++) {
            RemoteDevice d = devices[i];
            if (d == null) {
                continue;
            }
            String address = d.getBluetoothAddress();
            if (address == null) {
                continue;
            }
            address = address.toUpperCase();
            if (deviceAddresses.contains(address)) {
                continue;
            }
            String name = null;
            try {
                name = d.getFriendlyName(false);
            } catch (Exception e) {
                // Không lấy được tên — dùng địa chỉ MAC.
            }
            if (name == null || name.length() == 0) {
                name = address;
            }
            deviceAddresses.addElement(address);
            deviceList.append(name + " (" + address + ")", null);
        }
    }

    private void startInquiry() {
        if (inquiryRunning) {
            return;
        }
        try {
            LocalDevice local = LocalDevice.getLocalDevice();
            DiscoveryAgent agent = local.getDiscoveryAgent();
            boolean started = agent.startInquiry(DiscoveryAgent.GIAC, this);
            if (started) {
                inquiryRunning = true;
                if (deviceList != null) {
                    deviceList.setTitle("Đang quét Bluetooth...");
                }
            } else if (deviceList != null) {
                deviceList.setTitle("Không quét được — thử lại");
            }
        } catch (BluetoothStateException e) {
            if (deviceList != null) {
                deviceList.setTitle("Bluetooth đang tắt");
            }
        } catch (Exception e) {
            if (deviceList != null) {
                deviceList.setTitle("Lỗi quét Bluetooth");
            }
        }
    }

    private void cancelInquiry() {
        if (!inquiryRunning) {
            return;
        }
        inquiryRunning = false;
        try {
            LocalDevice.getLocalDevice().getDiscoveryAgent().cancelInquiry(this);
        } catch (Exception e) {
            // Bỏ qua.
        }
    }

    public void deviceDiscovered(RemoteDevice btDevice, DeviceClass cod) {
        if (!inquiryRunning || btDevice == null) {
            return;
        }
        String address = btDevice.getBluetoothAddress();
        if (address == null) {
            return;
        }
        final String finalAddress = address.toUpperCase();
        String name = null;
        try {
            name = btDevice.getFriendlyName(false);
        } catch (Exception e) {
            // Không lấy được tên — dùng địa chỉ MAC.
        }
        if (name == null || name.length() == 0) {
            name = finalAddress;
        }
        final String finalName = name;
        runOnUi(new Runnable() {
            public void run() {
                if (deviceList == null || deviceAddresses.contains(finalAddress)) {
                    return;
                }
                deviceAddresses.addElement(finalAddress);
                deviceList.append(finalName + " (" + finalAddress + ")", null);
                deviceList.setTitle("Đang quét Bluetooth... (" + deviceAddresses.size() + ")");
            }
        });
    }

    public void inquiryCompleted(int discType) {
        inquiryRunning = false;
        final int type = discType;
        runOnUi(new Runnable() {
            public void run() {
                if (deviceList == null) {
                    return;
                }
                if (type == DiscoveryListener.INQUIRY_ERROR) {
                    deviceList.setTitle("Lỗi quét Bluetooth");
                } else if (deviceList.size() == 0) {
                    deviceList.setTitle("Không tìm thấy — thử lại");
                } else {
                    deviceList.setTitle("Chọn điện thoại Android");
                }
            }
        });
    }

    public void servicesDiscovered(int transID, ServiceRecord[] servRecord) {
        // Không dùng trong quét thiết bị.
    }

    public void serviceSearchCompleted(int transID, int respCode) {
        // Không dùng trong quét thiết bị.
    }

    private void runOnUi(Runnable runnable) {
        if (display == null) {
            return;
        }
        try {
            display.callSerially(runnable);
        } catch (Exception e) {
            // MIDlet đã đóng.
        }
    }

    private void showMacBox() {
        if (macBox == null) {
            macBox = new TextBox("Nhập MAC (12 ký tự hex)", savedMac, 17, TextField.ANY);
            macBox.addCommand(okMacCommand);
            macBox.addCommand(cancelMacCommand);
            macBox.setCommandListener(this);
        } else {
            macBox.setString(savedMac);
            macBox.setTitle("Nhập MAC (12 ký tự hex)");
        }
        display.setCurrent(macBox);
    }

    private static String normalizeMac(String input) {
        if (input == null) {
            return "";
        }
        StringBuffer sb = new StringBuffer();
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == ':' || c == '-' || c == ' ') {
                continue;
            }
            sb.append(c);
        }
        String mac = sb.toString().toUpperCase();
        if (mac.length() != 12) {
            return "";
        }
        for (int i = 0; i < 12; i++) {
            char c = mac.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F');
            if (!ok) {
                return "";
            }
        }
        return mac;
    }

    public void commandAction(Command c, Displayable d) {
        if (c == exitCommand) {
            exitApp();
            return;
        }
        if (d == deviceList) {
            if (c == selectCommand || c == List.SELECT_COMMAND) {
                int index = deviceList.getSelectedIndex();
                if (index >= 0 && index < deviceAddresses.size()) {
                    showMap((String) deviceAddresses.elementAt(index));
                }
            } else if (c == scanCommand) {
                loadKnownDevices();
            } else if (c == inquiryCommand) {
                startInquiry();
            } else if (c == manualCommand) {
                showMacBox();
            }
        } else if (d == macBox) {
            if (c == okMacCommand) {
                String mac = normalizeMac(macBox.getString());
                if (mac.length() == 12) {
                    showMap(mac);
                } else {
                    macBox.setTitle("MAC không hợp lệ (cần 12 ký tự hex)");
                }
            } else if (c == cancelMacCommand) {
                display.setCurrent(deviceList);
            }
        } else if (d == mapCanvas) {
            if (c == changeDeviceCommand) {
                showDeviceList();
            } else if (c == reconnectCommand) {
                if (savedMac.length() > 0) {
                    startConnection(savedMac);
                }
            }
        }
    }

    private String loadMac() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RECORD_STORE, true);
            if (rs.getNumRecords() > 0) {
                byte[] data = rs.getRecord(1);
                if (data != null) {
                    return new String(data, "UTF-8").trim();
                }
            }
        } catch (Exception e) {
            // Chưa có cấu hình lưu.
        } finally {
            if (rs != null) {
                try {
                    rs.closeRecordStore();
                } catch (Exception e) {
                    // Bỏ qua.
                }
            }
        }
        return "";
    }

    private void saveMac(String mac) {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RECORD_STORE, true);
            byte[] data = mac.getBytes("UTF-8");
            if (rs.getNumRecords() > 0) {
                rs.setRecord(1, data, 0, data.length);
            } else {
                rs.addRecord(data, 0, data.length);
            }
        } catch (Exception e) {
            // Không lưu được — vẫn kết nối bình thường.
        } finally {
            if (rs != null) {
                try {
                    rs.closeRecordStore();
                } catch (Exception e) {
                    // Bỏ qua.
                }
            }
        }
    }
}
