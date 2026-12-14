package vn.edu.qnu.events.auth;

public interface GoogleIdTokenVerifier {

    GoogleUserClaims verify(String idToken);
}
