package vn.edu.qnu.events.mail;

/** Cổng gửi email; hiện mới chỉ có adapter ghi ra thư mục cho môi trường dev (TBD-NFR-05 chưa chốt kênh gửi). */
public interface EmailSender {

    void send(EmailMessage message);
}
