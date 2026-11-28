package com.mouse.mes.service;

import org.springframework.jdbc.core.JdbcTemplate;

import java.security.GeneralSecurityException;
import java.util.List;

final class FaceTemplateStore {
    private final JdbcTemplate db;
    private final FaceTemplateCipher cipher;
    private final String keyId;

    FaceTemplateStore(JdbcTemplate db, FaceTemplateCipher cipher, String keyId) {
        this.db = db;
        this.cipher = cipher;
        this.keyId = keyId;
    }

    void save(long userId, String model, byte[] embedding) throws GeneralSecurityException {
        save(userId, model, embedding, "CAMERA");
    }

    void save(long userId, String model, byte[] embedding, String source) throws GeneralSecurityException {
        var encrypted = cipher.encrypt(userId, model, embedding);
        db.update("""
                INSERT INTO mm_face_template(user_id,model_version,key_id,nonce,encrypted_embedding,enrollment_source)
                VALUES(?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE model_version=VALUES(model_version),key_id=VALUES(key_id),
                    nonce=VALUES(nonce),encrypted_embedding=VALUES(encrypted_embedding),enrolled_at=NOW(),enrollment_source=VALUES(enrollment_source)
                """, userId, model, keyId, encrypted.nonce(), encrypted.ciphertext(), source);
    }

    String enrolledAt(long userId, String model) {
        var rows = db.queryForList("""
                SELECT DATE_FORMAT(enrolled_at, '%Y-%m-%d %H:%i:%s')
                FROM mm_face_template WHERE user_id=? AND model_version=? AND key_id=?
                """, String.class, userId, model, keyId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    String enrolledSource(long userId, String model) {
        var rows = db.queryForList("SELECT enrollment_source FROM mm_face_template WHERE user_id=? AND model_version=? AND key_id=?",
                String.class, userId, model, keyId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    boolean requiresUpgrade(long userId, String model) {
        Integer count = db.queryForObject(
                "SELECT COUNT(*) FROM mm_face_template WHERE user_id=? AND model_version<>?",
                Integer.class, userId, model);
        return count != null && count > 0;
    }

    void remove(long userId) {
        db.update("DELETE FROM mm_face_template WHERE user_id=?", userId);
    }

    List<Candidate> enrollmentCandidates(String model) {
        // Retain duplicate protection for disabled accounts too; never mix model versions.
        return db.query("""
                SELECT user_id,model_version,nonce,encrypted_embedding FROM mm_face_template
                WHERE model_version=? AND key_id=?
                """, (rs, row) -> new Candidate(rs.getLong("user_id"), rs.getString("model_version"),
                new FaceTemplateCipher.Encrypted(rs.getBytes("nonce"), rs.getBytes("encrypted_embedding"))), model, keyId);
    }

    List<Candidate> candidates(String model) {
        return db.query("""
                SELECT f.user_id,f.model_version,f.nonce,f.encrypted_embedding
                FROM mm_face_template f JOIN t_user u ON u.id=f.user_id
                WHERE f.model_version=? AND f.key_id=? AND u.status=1 AND u.deleted=0
                """, (rs, row) -> new Candidate(rs.getLong("user_id"), rs.getString("model_version"),
                new FaceTemplateCipher.Encrypted(rs.getBytes("nonce"), rs.getBytes("encrypted_embedding"))),
                model, keyId);
    }

    boolean hasActiveCandidates(String model) {
        Integer count = db.queryForObject("""
                SELECT COUNT(*)
                FROM mm_face_template f JOIN t_user u ON u.id=f.user_id
                WHERE f.model_version=? AND f.key_id=? AND u.status=1 AND u.deleted=0
                """, Integer.class, model, keyId);
        return count != null && count > 0;
    }

    byte[] embedding(String model, Candidate candidate) throws GeneralSecurityException {
        return cipher.decrypt(candidate.userId(), candidate.model(), candidate.template());
    }

    record Candidate(long userId, String model, FaceTemplateCipher.Encrypted template) {}
}
