package com.campushub.modules.auth.service;

public interface GoogleTokenVerifier {

    record GoogleUserInfo(String sub, String email, String fullName, boolean emailVerified) {}

    GoogleUserInfo verify(String idToken);
}
