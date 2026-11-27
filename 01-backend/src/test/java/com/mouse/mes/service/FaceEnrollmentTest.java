package com.mouse.mes.service;

import com.mouse.mes.entity.User;
import com.mouse.mes.mapper.UserMapper;
import com.mouse.mes.util.Passwords;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.net.URI;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FaceEnrollmentTest {
    @Test void duplicateOtherAccountCannotOverwriteTemplateButOwnUpdateIsAllowed() throws Exception {
        var users = mock(UserMapper.class);
        var user = new User(); user.setStatus(1); user.setDeleted(0);
        user.setPassword(Passwords.encode("test-password"));
        when(users.findById(1L)).thenReturn(user);
        var challenges = mock(FaceChallengeService.class);
        var service = new FaceLoginService(challenges, mock(JdbcTemplate.class), users,
                URI.create("http://127.0.0.1:8091"), "x".repeat(32), "v2",
                Base64.getEncoder().encodeToString(new byte[32]), "test", 0.75, 0.10);
        var inference = mock(FaceInferenceClient.class);
        var templates = mock(FaceTemplateStore.class);
        ReflectionTestUtils.setField(service, "inference", inference);
        ReflectionTestUtils.setField(service, "templates", templates);
        ReflectionTestUtils.setField(service, "duplicateThreshold", 0.75);
        var challenge = UUID.randomUUID(); var frames = List.of("frame");
        when(inference.enrollmentEmbedding(challenge, frames)).thenReturn(new float[]{1,0});
        var other = new FaceTemplateStore.Candidate(2, "v2", null);
        when(templates.enrollmentCandidates("v2")).thenReturn(List.of(other));
        when(templates.embedding("v2", other)).thenReturn(FaceMatcher.encode(new float[]{1,0}));
        assertThrows(IllegalArgumentException.class, () -> service.enroll(1,"test-password",challenge,frames));
        verify(templates, never()).save(anyLong(), anyString(), any());
        when(templates.enrollmentCandidates("v2")).thenReturn(List.of(new FaceTemplateStore.Candidate(1,"v2",null)));
        service.enroll(1,"test-password",challenge,frames);
        verify(templates).save(eq(1L), eq("v2"), any());
        when(inference.photoEmbedding("photo")).thenReturn(new float[]{1,0});
        service.enrollPhoto(1,1,"test-password","photo",false);
        verify(templates).save(eq(1L), eq("v2"), any(), eq("PHOTO"));
        assertThrows(IllegalArgumentException.class, () -> service.enrollPhoto(1,2,"test-password","photo",false));
        assertThrows(IllegalArgumentException.class, () -> service.enrollPhoto(1,1,"wrong-password","photo",false));
        when(templates.enrollmentCandidates("v2")).thenReturn(List.of(other));
        assertThrows(IllegalArgumentException.class, () -> service.enrollPhoto(1,1,"test-password","photo",false));
        verify(templates).save(eq(1L), eq("v2"), any(), eq("PHOTO"));
        assertThrows(IllegalArgumentException.class, () -> service.remove(1,"test-password"));
        verify(templates, never()).remove(anyLong());
    }
}