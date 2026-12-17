package vn.edu.qnu.events.attendance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "attendances")
public class Attendance {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "student_id", nullable = false)
    private UUID studentId;

    @Column(nullable = false, length = 20)
    private String method = "DYNAMIC_QR";

    @Column(nullable = false, length = 20)
    private String status = "ACCEPTED";

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "gps_lat")
    private Double gpsLat;

    @Column(name = "gps_lng")
    private Double gpsLng;

    @Column(name = "gps_accuracy")
    private Double gpsAccuracy;

    @Column(name = "checkin_distance_meters")
    private Double checkinDistanceMeters;

    @Column(name = "suspicious_flag", nullable = false)
    private boolean suspiciousFlag = false;

    @Column(name = "suspicious_reason", length = 200)
    private String suspiciousReason;

    @Column(name = "is_offline_late_sync", nullable = false)
    private boolean offlineLateSync = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Attendance() {}

    public Attendance(UUID id, UUID eventId, UUID studentId, String method, String status, Instant recordedAt) {
        this.id = id != null ? id : UUID.randomUUID();
        this.eventId = eventId;
        this.studentId = studentId;
        this.method = method != null ? method : "DYNAMIC_QR";
        this.status = status != null ? status : "ACCEPTED";
        this.recordedAt = recordedAt != null ? recordedAt : Instant.now();
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getEventId() { return eventId; }
    public UUID getStudentId() { return studentId; }
    public String getMethod() { return method; }
    public String getStatus() { return status; }
    public Instant getRecordedAt() { return recordedAt; }
    public Double getGpsLat() { return gpsLat; }
    public Double getGpsLng() { return gpsLng; }
    public Double getGpsAccuracy() { return gpsAccuracy; }
    public Double getCheckinDistanceMeters() { return checkinDistanceMeters; }
    public boolean isSuspiciousFlag() { return suspiciousFlag; }
    public String getSuspiciousReason() { return suspiciousReason; }
    public boolean isOfflineLateSync() { return offlineLateSync; }
    public Instant getCreatedAt() { return createdAt; }

    public void setId(UUID id) { this.id = id; }
    public void setEventId(UUID eventId) { this.eventId = eventId; }
    public void setStudentId(UUID studentId) { this.studentId = studentId; }
    public void setMethod(String method) { this.method = method; }
    public void setStatus(String status) { this.status = status; }
    public void setRecordedAt(Instant recordedAt) { this.recordedAt = recordedAt; }
    public void setGpsLat(Double gpsLat) { this.gpsLat = gpsLat; }
    public void setGpsLng(Double gpsLng) { this.gpsLng = gpsLng; }
    public void setGpsAccuracy(Double gpsAccuracy) { this.gpsAccuracy = gpsAccuracy; }
    public void setCheckinDistanceMeters(Double checkinDistanceMeters) { this.checkinDistanceMeters = checkinDistanceMeters; }
    public void setSuspiciousFlag(boolean suspiciousFlag) { this.suspiciousFlag = suspiciousFlag; }
    public void setSuspiciousReason(String suspiciousReason) { this.suspiciousReason = suspiciousReason; }
    public void setOfflineLateSync(boolean offlineLateSync) { this.offlineLateSync = offlineLateSync; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
