package com.mouse.mes.service;

import com.mouse.mes.mapper.UserMapper;
import com.mouse.mes.util.Passwords;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "mes.face.enabled", havingValue = "true")
public class FaceLoginService {
    private final FaceChallengeService challenges;
    private final FaceInferenceClient inference;
    private final FaceTemplateStore templates;
    private final UserMapper users;
    private final String model;
    private final double threshold;
    private final double margin;
    @Value("${mes.face.enrollment-duplicate-threshold:0.75}")
    private double duplicateThreshold;

    public FaceLoginService(FaceChallengeService challenges, JdbcTemplate db, UserMapper users,
                            @Value("${mes.face.endpoint}") URI endpoint,
                            @Value("${mes.face.secret}") String secret,
                            @Value("${mes.face.model}") String model,
                            @Value("${mes.face.key}") String key,
                            @Value("${mes.face.key-id}") String keyId,
                            @Value("${mes.face.threshold}") double threshold,
                            @Value("${mes.face.margin}") double margin) {
        this.challenges = challenges;
        this.inference = new FaceInferenceClient(endpoint, secret, model);
        this.templates = new FaceTemplateStore(db, new FaceTemplateCipher(Base64.getDecoder().decode(key)), keyId);
        this.users = users;
        this.model = model;
        this.threshold = threshold;
        this.margin = margin;
    }

    public UUID challenge(Long employeeId) {
        return challenges.issue(employeeId);
    }

    public synchronized void enroll(long employeeId, String password, UUID challenge, List<String> frames)
            throws GeneralSecurityException {
        challenges.consume(challenge, employeeId);
        requirePassword(employeeId, password);
        if (!(duplicateThreshold > 0 && duplicateThreshold <= 1)) {
            throw new IllegalArgumentException("人脸录入检查配置异常，请联系管理员");
        }
        float[] probe = inference.enrollmentEmbedding(challenge, frames);
        var duplicate = new FaceMatcher(probe);
        for (var candidate : templates.enrollmentCandidates(model)) {
            if (candidate.userId() != employeeId) {
                duplicate.consider(candidate.userId(), templates.embedding(model, candidate));
            }
        }
        if (duplicate.hasMatchAtLeast(duplicateThreshold)) {
            throw new IllegalArgumentException("该人脸可能已绑定其他账号，请联系管理员核实；本次未保存");
        }
        byte[] embedding = FaceMatcher.encode(probe);
        requirePassword(employeeId, password);
        templates.save(employeeId, model, embedding);
    }

    public void checkNewEmployeePhoto(String photo) throws GeneralSecurityException {
        var probe = inference.photoEmbedding(photo);
        var duplicate = new FaceMatcher(probe);
        for (var candidate : templates.enrollmentCandidates(model)) duplicate.consider(candidate.userId(), templates.embedding(model, candidate));
        if (duplicate.hasMatchAtLeast(duplicateThreshold)) throw new IllegalArgumentException("该人脸可能已绑定其他账号，请更换照片或核实已有账号");
    }

    public synchronized void enrollPhoto(long actorId, long employeeId, String password, String photo, boolean administrator)
            throws GeneralSecurityException {
        if (!administrator) requirePassword(actorId, password);
        if (!administrator && actorId != employeeId) throw new IllegalArgumentException("只能更新本人面部信息");
        var target = users.findById(employeeId);
        if (target == null || !Integer.valueOf(1).equals(target.getStatus()) || Integer.valueOf(1).equals(target.getDeleted())) {
            throw new IllegalArgumentException("目标账号不存在或已停用");
        }
        var probe = inference.photoEmbedding(photo);
        var duplicate = new FaceMatcher(probe);
        for (var candidate : templates.enrollmentCandidates(model)) {
            if (candidate.userId() != employeeId) duplicate.consider(candidate.userId(), templates.embedding(model, candidate));
        }
        if (!(duplicateThreshold > 0 && duplicateThreshold <= 1) || duplicate.hasMatchAtLeast(duplicateThreshold)) {
            throw new IllegalArgumentException("该人脸可能已绑定其他账号，请联系管理员核实；本次未保存");
        }
        if (!administrator) requirePassword(actorId, password);
        templates.save(employeeId, model, FaceMatcher.encode(probe), "PHOTO");
    }

    public String enrolledSource(long employeeId) { return templates.enrolledSource(employeeId, model); }

    public String enrolledAt(long employeeId) {
        return templates.enrolledAt(employeeId, model);
    }

    public boolean requiresUpgrade(long employeeId) {
        return templates.requiresUpgrade(employeeId, model);
    }

    public void disable(long employeeId) { templates.remove(employeeId); }

    public void remove(long employeeId, String password) {
        requirePassword(employeeId, password);
        if (templates.enrolledAt(employeeId, model) == null && !templates.requiresUpgrade(employeeId, model)) {
            throw new IllegalArgumentException("当前账号未绑定人脸，无需解绑");
        }
        templates.remove(employeeId);
    }

    public OptionalLong identify(UUID challenge, List<String> frames) throws GeneralSecurityException {
        challenges.consume(challenge, null);
        org.slf4j.MDC.put("faceChallenge", challenge.toString());
        try {
            var probe = inference.embedding(challenge, frames);
            var matcher = new FaceMatcher(probe);
            for (var candidate : templates.candidates(model)) {
                matcher.consider(candidate.userId(), templates.embedding(model, candidate));
            }
            return matcher.result(threshold, margin);
        } finally {
            org.slf4j.MDC.remove("faceChallenge");
        }
    }

    public boolean hasEnrolledFaces() {
        return templates.hasActiveCandidates(model);
    }

    public void verifyOperationPassword(long employeeId, String password) { requirePassword(employeeId, password); }

    private void requirePassword(long employeeId, String password) {
        var user = users.findById(employeeId);
        if (user == null || !Integer.valueOf(1).equals(user.getStatus())
                || Integer.valueOf(1).equals(user.getDeleted())
                || !Passwords.matches(password, user.getPassword())) {
            throw new IllegalArgumentException("请验证当前账号密码");
        }
    }
}
