package vn.edu.qnu.events.mail;

/** Một email dạng văn bản thuần cần gửi đi. */
public record EmailMessage(String recipient, String subject, String text) {}
