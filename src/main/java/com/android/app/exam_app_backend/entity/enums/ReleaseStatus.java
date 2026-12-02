package com.android.app.exam_app_backend.entity.enums;

public enum ReleaseStatus {
    SCHEDULED,
    RELEASED,
    CLOSED,
    REVOKED;

    public boolean isActive() {
        return this == SCHEDULED || this == RELEASED;
    }
}
