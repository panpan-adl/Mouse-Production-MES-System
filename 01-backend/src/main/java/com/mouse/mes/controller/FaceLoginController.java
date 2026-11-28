package com.mouse.mes.controller;

import com.mouse.mes.dto.LoginResponse;
import com.mouse.mes.mapper.UserMapper;
import com.mouse.mes.service.AccountService;
import com.mouse.mes.service.FaceLoginService;
import com.mouse.mes.util.JsonResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientException;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.UUID;

@RestController
@ConditionalOnProperty(name = "mes.face.enabled", havingValue = "true")
public class FaceLoginController {
    private final FaceLoginService faces;
    private final AuthController auth;
    private final UserMapper users;
    private final AccountService accounts;

    public FaceLoginController(FaceLoginService faces, AuthController auth, UserMapper users, AccountService accounts) {
        this.faces = faces;
        this.auth = auth;
        this.users = users;
        this.accounts = accounts;
    }

    @PostMapping("/api/auth/face/challenge")
    public JsonResult<UUID> loginChallenge() {
        return JsonResult.success(faces.challenge(null));
    }

    @PostMapping("/api/auth/face/login")
    public JsonResult<LoginResponse> login(@RequestBody Capture input, HttpServletRequest request) {
        try {
            if (!faces.hasEnrolledFaces()) {
                return JsonResult.error(400, "系统中尚未录入可用人脸，请先使用密码登录并在个人中心完成人脸录入");
            }
            var match = faces.identify(input.challenge(), input.frames());
            if (match.isEmpty()) {
                return JsonResult.error(400, "人脸未匹配，请重试或使用密码");
            }
            long id = match.getAsLong();
            long version = accounts.sessionVersion(id);
            var user = users.findById(id);
            if (user == null || user.getPassword() == null || user.getPassword().isBlank()) {
                return JsonResult.error(400, "请先完成密码设置");
            }
            return auth.issueSession(user, version, request, "人脸");
        } catch (HttpServerErrorException.ServiceUnavailable e) {
            return JsonResult.error(503, "人脸服务繁忙，请稍后重新采集");
        } catch (RestClientException | GeneralSecurityException e) {
            return JsonResult.error(503, "人脸服务暂不可用，请使用密码");
        } catch (IllegalArgumentException e) {
            return JsonResult.error(400, e.getMessage());
        }
    }

    @PostMapping("/api/account/face/challenge")
    public JsonResult<UUID> enrollmentChallenge(HttpServletRequest request) {
        return JsonResult.success(faces.challenge(employee(request)));
    }

    @GetMapping("/api/account/face")
    public JsonResult<BindingStatus> status(HttpServletRequest request) {
        return JsonResult.success(new BindingStatus(faces.enrolledAt(employee(request)), faces.requiresUpgrade(employee(request)), true, faces.enrolledSource(employee(request))));
    }

    public record BindingStatus(String enrolledAt, boolean requiresUpgrade, boolean enrollmentChecks, String enrollmentSource) {}

    @PutMapping("/api/account/face")
    public JsonResult<?> enroll(@RequestBody Capture input, HttpServletRequest request) {
        try {
            faces.enroll(employee(request), input.password(), input.challenge(), input.frames());
            return JsonResult.success();
        } catch (HttpServerErrorException.ServiceUnavailable e) {
            return JsonResult.error(503, "人脸服务繁忙，请稍后重新采集");
        } catch (RestClientException | GeneralSecurityException e) {
            return JsonResult.error(503, "人脸服务暂不可用，请使用密码");
        } catch (IllegalArgumentException e) {
            return JsonResult.error(400, e.getMessage());
        }
    }

    @PostMapping("/api/account/face/verify-password")
    public JsonResult<?> verifyFacePassword(@RequestBody PasswordInput input, HttpServletRequest request) {
        try { faces.verifyOperationPassword(employee(request), input.password()); return JsonResult.success(); }
        catch (IllegalArgumentException e) { return JsonResult.error(400, "当前密码不正确，请重新输入"); }
    }

    @PostMapping("/api/account/face/disable")
    public JsonResult<?> disableFace(HttpServletRequest request) {
        faces.disable(employee(request));
        return JsonResult.success();
    }

    @PostMapping("/api/account/face/remove")
    public JsonResult<?> remove(@RequestBody PasswordInput input, HttpServletRequest request) {
        try {
            faces.remove(employee(request), input.password());
            return JsonResult.success();
        } catch (IllegalArgumentException e) {
            return JsonResult.error(400, e.getMessage());
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.mouse.mes.mapper.OperationLogMapper operationLogs;

    @PostMapping("/api/users/face/photo/check")
    public JsonResult<?> checkNewPhoto(@RequestBody PhotoInput input, HttpServletRequest request) {
        var actor = (LoginResponse) request.getAttribute("userInfo");
        if (!Long.valueOf(9).equals(actor.getRoleId())) return JsonResult.error(403, "仅管理员可检测入职照片");
        try { faces.checkNewEmployeePhoto(input.photo()); return JsonResult.success(); }
        catch (IllegalArgumentException e) { return JsonResult.error(400, e.getMessage()); }
        catch (RestClientException | GeneralSecurityException e) { return JsonResult.error(503, "照片检测暂不可用，请稍后重试或移除照片"); }
    }

    @PutMapping("/api/account/face/photo")
    public JsonResult<?> ownPhoto(@RequestBody PhotoInput input, HttpServletRequest request) {
        return savePhoto(employee(request), input, request, false);
    }

    @PutMapping("/api/users/{id}/face/photo")
    public JsonResult<?> administratorPhoto(@PathVariable long id, @RequestBody PhotoInput input, HttpServletRequest request) {
        var actor = (LoginResponse) request.getAttribute("userInfo");
        if (!Long.valueOf(9).equals(actor.getRoleId())) return JsonResult.error(403, "仅管理员可为其他账号录入人脸");
        return savePhoto(id, input, request, true);
    }

    private JsonResult<?> savePhoto(long id, PhotoInput input, HttpServletRequest request, boolean administrator) {
        try {
            faces.enrollPhoto(employee(request), id, input.password(), input.photo(), administrator);
            var actor = (LoginResponse) request.getAttribute("userInfo");
            var log = new com.mouse.mes.entity.OperationLog();
            log.setUserId(actor.getId()); log.setUserCode(actor.getUserCode()); log.setUsername(actor.getUsername());
            log.setModule("人脸管理"); log.setOperation("照片录入/更新，目标账号ID=" + id);
            log.setMethod("PUT"); log.setRequestUrl(request.getRequestURI());
            log.setOperateIp(request.getRemoteAddr()); log.setOperateTime(new java.util.Date()); log.setStatus(1);
            operationLogs.insert(log);
            return JsonResult.success();
        } catch (IllegalArgumentException e) { return JsonResult.error(400, e.getMessage()); }
        catch (RestClientException | GeneralSecurityException e) { return JsonResult.error(503, "照片录入服务暂不可用，请稍后重试"); }
    }
    public record PhotoInput(String password, String photo) {}

    private long employee(HttpServletRequest request) {
        return ((LoginResponse) request.getAttribute("userInfo")).getId();
    }

    public record Capture(UUID challenge, List<String> frames, String password) {}
    public record PasswordInput(String password) {}
}
