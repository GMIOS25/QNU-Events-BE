package vn.edu.qnu.events.admin;

public enum ClassAssignmentType {
    BCS("BCS_CLASS_ASSIGNMENT"),
    ADVISOR("ADVISOR_CLASS_ASSIGNMENT");

    private final String auditTargetType;

    ClassAssignmentType(String auditTargetType) {
        this.auditTargetType = auditTargetType;
    }

    public String auditTargetType() {
        return auditTargetType;
    }
}
