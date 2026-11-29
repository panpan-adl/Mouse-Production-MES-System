package com.mouse.mes.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.dto.LoginResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

/** Administrator-only bounded request used to verify least-connections routing. */
@RestController
@ConditionalOnProperty(name = "mes.task2.enabled", havingValue = "true")
public class Task2InstanceController {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Task2InstanceController.class);
    private final ObjectMapper json;
    private final String instance;

    public Task2InstanceController(ObjectMapper json, @Value("${mes.instance-id:default}") String instance) {
        this.json = json;
        this.instance = instance;
    }

    @GetMapping("/api/task2/instance")
    public Object instance(@RequestParam(defaultValue = "0") int delayMs, HttpServletRequest request)
            throws InterruptedException {
        requireAdministrator(request);
        if (delayMs < 0 || delayMs > 2000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (delayMs > 0) log.info("Task2 hold START instance={} delayMs={}", instance, delayMs);
        Thread.sleep(delayMs);
        return Map.of("instance", instance, "delayMs", delayMs);
    }

    private void requireAdministrator(HttpServletRequest request) {
        LoginResponse actor = json.convertValue(request.getAttribute("userInfo"), LoginResponse.class);
        if (actor == null || !Long.valueOf(9).equals(actor.getRoleId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.mouse.mes.service.ProductCache productCache;

    @GetMapping("/api/task2/evidence")
    public Object evidence(HttpServletRequest request) throws java.io.IOException {
        requireAdministrator(request);
        var root = java.nio.file.Path.of("..", ".runtime", "task2");
        var result = new java.util.LinkedHashMap<String, Object>();
        for (String name : java.util.List.of("state", "verification")) {
            var file = root.resolve(name + ".json");
            if (java.nio.file.Files.isRegularFile(file)) {
                String content = java.nio.file.Files.readString(file).replace("\uFEFF", "");
                result.put(name, json.readValue(content, Map.class));
            }
        }
        result.put("servedBy", instance);
        return result;
    }

    /** Clear only this business cache so an administrator can reproduce MISS then HIT. */
    @PostMapping("/api/task2/cache/{id}/evict")
    public Object evict(@PathVariable long id, HttpServletRequest request) {
        requireAdministrator(request);
        if (id < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        productCache.beforeWrite(id);
        return Map.of("evicted", id);
    }
}
