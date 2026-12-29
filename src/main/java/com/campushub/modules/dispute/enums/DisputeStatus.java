package com.campushub.modules.dispute.enums;

public enum DisputeStatus {
    OPEN("Đang chờ Admin xử lý"),
    RESOLVED_REFUND_BUYER("Đã giải quyết · Hoàn tiền cho bên mua hoặc thuê"),
    RESOLVED_PAYOUT_SELLER("Đã giải quyết · Giữ giao dịch"),
    RECONCILIATION_REQUIRED("Chờ đối soát sau hạn"),
    RECONCILED("Đã đối soát"),
    CANCELLED("Người mua đã rút khiếu nại");

    private final String description;

    DisputeStatus(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }
}

