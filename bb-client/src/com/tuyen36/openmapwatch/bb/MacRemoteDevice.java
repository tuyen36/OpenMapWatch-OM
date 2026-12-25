package com.tuyen36.openmapwatch.bb;

import javax.bluetooth.RemoteDevice;

/**
 * Tạo RemoteDevice từ địa chỉ MAC đã lưu (JSR-82 không có factory công khai).
 * Dùng cho tìm dịch vụ SDP; nếu ROM không cho phép, CompanionConnection tự fallback
 * sang kết nối thẳng btspp://MAC:kenh.
 */
public class MacRemoteDevice extends RemoteDevice {

    public MacRemoteDevice(String address) {
        super(address);
    }
}
