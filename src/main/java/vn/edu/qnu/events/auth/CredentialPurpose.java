package vn.edu.qnu.events.auth;

/** Mục đích của một bản ghi `credential_tokens`; `name()` là giá trị lưu ở cột `purpose`. */
public enum CredentialPurpose {
    ACTIVATION,
    PASSWORD_RESET
}
