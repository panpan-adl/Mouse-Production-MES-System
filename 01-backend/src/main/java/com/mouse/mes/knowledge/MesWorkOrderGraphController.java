package com.mouse.mes.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.dto.LoginResponse;
import com.mouse.mes.util.JsonResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge/business-graph")
public class MesWorkOrderGraphController {
    private final MesWorkOrderGraphService service;
    private final ObjectMapper json;

    public MesWorkOrderGraphController(MesWorkOrderGraphService service, ObjectMapper json) {
        this.service = service;
        this.json = json;
    }

    @GetMapping("/work-orders")
    public Object workOrders(HttpServletRequest request) {
        requireAdmin(request);
        return JsonResult.success(service.recentWorkOrders());
    }

    @GetMapping
    public Object inspect(@RequestParam String code, HttpServletRequest request) {
        requireAdmin(request);
        return JsonResult.success(service.inspect(code));
    }

    @PostMapping("/import")
    public Object importGraph(@RequestParam String code, HttpServletRequest request) {
        requireAdmin(request);
        return JsonResult.success(service.importWorkOrder(code));
    }

    private void requireAdmin(HttpServletRequest request) {
        LoginResponse user = json.convertValue(request.getAttribute("userInfo"), LoginResponse.class);
        if (user == null || !Long.valueOf(9).equals(user.getRoleId())) {
            throw new SecurityException("仅管理员可查询和导入业务图谱");
        }
    }

    @ExceptionHandler(SecurityException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Object denied(SecurityException e) { return JsonResult.error(403, e.getMessage()); }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Object invalid(IllegalArgumentException e) { return JsonResult.error(400, e.getMessage()); }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Object neo4jUnavailable(IllegalStateException e) { return JsonResult.error(503, e.getMessage()); }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Object mysqlUnavailable() { return JsonResult.error(503, "无法读取 MySQL 工单，请检查数据库和业务表"); }
}
