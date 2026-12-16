package com.sidhant.fraudmanagement.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HexFormat;

/** Cursor values select an ordering boundary and confer no access privileges. */
public record PageCursor(LocalDateTime createdAt, long id, Double risk) {
    public String encode(String scope) {
        String value = scopeFingerprint(scope) + "|" + createdAt + "|" + id + "|" + (risk == null ? "" : risk);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    public static PageCursor decode(String encoded, String scope) {
        try {
            if (encoded == null || encoded.length() > 256) throw new IllegalArgumentException();
            String[] fields = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8).split("\\|", -1);
            if (fields.length != 4 || !scopeFingerprint(scope).equals(fields[0])) throw new IllegalArgumentException();
            long id = Long.parseLong(fields[2]);
            Double risk = fields[3].isEmpty() ? null : Double.valueOf(fields[3]);
            if (id <= 0 || (risk != null && !Double.isFinite(risk))) throw new IllegalArgumentException();
            return new PageCursor(LocalDateTime.parse(fields[1]), id, risk);
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination cursor", invalid);
        }
    }
    private static String scopeFingerprint(String scope) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(scope.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
