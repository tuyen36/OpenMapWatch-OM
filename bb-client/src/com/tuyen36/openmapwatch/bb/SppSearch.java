package com.tuyen36.openmapwatch.bb;

import javax.bluetooth.BluetoothStateException;
import javax.bluetooth.DeviceClass;
import javax.bluetooth.DiscoveryAgent;
import javax.bluetooth.DiscoveryListener;
import javax.bluetooth.LocalDevice;
import javax.bluetooth.RemoteDevice;
import javax.bluetooth.ServiceRecord;
import javax.bluetooth.UUID;

/**
 * Tìm service Serial Port Profile (UUID 0x1101) trên điện thoại Android bằng SDP.
 * Chờ tối đa 15 giây để không treo luồng kết nối nếu Android không phản hồi.
 */
public class SppSearch implements DiscoveryListener {

    private final Object lock = new Object();
    private ServiceRecord record;
    private boolean done;
    private int transId = -1;

    public static ServiceRecord findService(RemoteDevice device) {
        SppSearch search = new SppSearch();
        return search.find(device);
    }

    private ServiceRecord find(RemoteDevice device) {
        try {
            LocalDevice local = LocalDevice.getLocalDevice();
            DiscoveryAgent agent = local.getDiscoveryAgent();
            UUID[] uuids = new UUID[] { new UUID(0x1101) };
            int[] attrs = new int[] { 0x0000, 0x0001, 0x0004, 0x0005, 0x0100 };
            synchronized (lock) {
                transId = agent.searchServices(attrs, uuids, device, this);
                long deadline = System.currentTimeMillis() + 15000L;
                while (!done) {
                    long wait = deadline - System.currentTimeMillis();
                    if (wait <= 0) {
                        break;
                    }
                    try {
                        lock.wait(wait);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        } catch (BluetoothStateException e) {
            // Bluetooth tắt hoặc đang bận — fallback kết nối trực tiếp.
        } catch (Exception e) {
            // Lỗi SDP — fallback kết nối trực tiếp.
        }
        synchronized (lock) {
            if (!done && transId >= 0) {
                try {
                    LocalDevice.getLocalDevice().getDiscoveryAgent().cancelServiceSearch(transId);
                } catch (Exception e) {
                    // Bỏ qua.
                }
            }
            return record;
        }
    }

    public void deviceDiscovered(RemoteDevice btDevice, DeviceClass cod) {
        // Không dùng trong tìm service.
    }

    public void servicesDiscovered(int transID, ServiceRecord[] servRecord) {
        if (servRecord == null) {
            return;
        }
        synchronized (lock) {
            for (int i = 0; i < servRecord.length; i++) {
                if (servRecord[i] != null) {
                    record = servRecord[i];
                    break;
                }
            }
        }
    }

    public void serviceSearchCompleted(int transID, int respCode) {
        synchronized (lock) {
            done = true;
            lock.notifyAll();
        }
    }

    public void inquiryCompleted(int discType) {
        // Không dùng trong tìm service.
    }
}
