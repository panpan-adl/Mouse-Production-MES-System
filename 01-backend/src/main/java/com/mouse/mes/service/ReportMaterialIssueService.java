package com.mouse.mes.service;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tops up this report's material demand through ordinary, traceable issue documents. */
@Service
public class ReportMaterialIssueService {
    private final JdbcTemplate db;
    private final MesDocumentService documents;

    public ReportMaterialIssueService(JdbcTemplate db, MesDocumentService documents) {
        this.db = db;
        this.documents = documents;
    }

    @Transactional
    public void issueForReport(long task, int quantity, long actor) {
        MesRulesService.require(quantity > 0, "本次完成数量必须大于0");
        db.queryForList("SELECT id FROM mm_guard WHERE id=1 FOR UPDATE");
        var contexts = db.queryForList("SELECT * FROM mm_task_context WHERE task_id=?", task);
        if (contexts.isEmpty()) return;
        var context = contexts.get(0);
        long workOrder = MesRulesService.id(context.get("work_order_id"));
        Object operation = context.get("operation_id");
        MesRulesService.require(!db.queryForList(
                "SELECT * FROM mm_work_output WHERE work_order_id=? AND operation_id=?", workOrder, operation).isEmpty(),
                "历史工单尚未建立工序耗料快照，请先核对迁移，禁止自动推算历史消耗");

        Map<Long, List<Map<String, Object>>> byWarehouse = new LinkedHashMap<>();
        var requirements = db.queryForList(
                "SELECT c.material_id,c.quantity_per_unit,m.material_code,m.material_name,w.material_id raw_material_id "
                + "FROM mm_work_consumption c JOIN t_material m ON m.id=c.material_id "
                + "LEFT JOIN mm_work_material w ON w.work_order_id=c.work_order_id AND w.material_id=c.material_id "
                + "WHERE c.work_order_id=? AND c.operation_id=? ORDER BY c.material_id", workOrder, operation);
        for (var use : requirements) {
            long material = MesRulesService.id(use.get("material_id"));
            BigDecimal needed = MesRulesService.dec(use.get("quantity_per_unit")).multiply(BigDecimal.valueOf(quantity));
            MesRulesService.require(needed.signum() >= 0 && needed.stripTrailingZeros().scale() <= 2,
                    "本次耗料精度超过库存两位小数，请按可精确核算的批量报工");
            BigDecimal available = BigDecimal.ZERO;
            for (var stock : db.queryForList(LineStockService.REPORT_STOCK_SQL, workOrder, material)) {
                available = available.add(MesRulesService.dec(stock.get("quantity")));
            }
            BigDecimal remaining = needed.subtract(available);
            if (remaining.signum() <= 0) continue;
            String name = use.get("material_code") + "（" + use.get("material_name") + "）";
            MesRulesService.require(use.get("raw_material_id") != null,
                    "前序产出不足：" + name + "，请先完成前序生产");

            // Allocate only usable lots and positions, excluding the shared line warehouse.
            // All materials are checked before any document is posted.
            var stocks = db.queryForList(
                    "SELECT i.* FROM t_inventory i JOIN t_warehouse w ON w.id=i.warehouse_id "
                    + "JOIN t_lot l ON l.id=i.lot_id AND l.material_id=i.material_id "
                    + "JOIN t_material m ON m.id=i.material_id LEFT JOIN t_location p ON p.id=i.location_id "
                    + "WHERE i.material_id=? AND i.is_deleted=0 AND i.quantity>0 AND w.status=1 "
                    + "AND w.warehouse_code<>'WH-A100-LINE' AND m.status=1 AND l.is_deleted=0 "
                    + "AND (l.expire_date IS NULL OR l.expire_date>NOW()) "
                    + "AND (i.location_id IS NULL OR (p.warehouse_id=i.warehouse_id AND p.is_deleted=0 AND p.status='1')) "
                    + "ORDER BY (l.expire_date IS NULL),l.expire_date,l.id,i.id FOR UPDATE", material);
            for (var stock : stocks) {
                if (remaining.signum() == 0) break;
                BigDecimal take = MesRulesService.dec(stock.get("quantity")).min(remaining);
                var row = new LinkedHashMap<String, Object>();
                row.put("material_id", material);
                row.put("lot_id", stock.get("lot_id"));
                row.put("location_id", stock.get("location_id"));
                row.put("quantity", take);
                byWarehouse.computeIfAbsent(MesRulesService.id(stock.get("warehouse_id")), k -> new ArrayList<>()).add(row);
                remaining = remaining.subtract(take);
            }
            MesRulesService.require(remaining.signum() == 0,
                    "自动领料失败：" + name + " 可用库存不足，还缺 " + remaining.stripTrailingZeros().toPlainString()
                    + "，请先完成采购入库或补充库存；本次报工未提交");
        }
        for (var warehouse : byWarehouse.entrySet()) {
            var rows = warehouse.getValue();
            for (int offset = 0; offset < rows.size(); offset += 200) {
                long document = documents.create(Map.of(
                        "kind", "LINE_ISSUE", "source_id", workOrder, "warehouse_id", warehouse.getKey(),
                        "reason", "报工自动领料：任务 " + task + "，本次报工数量 " + quantity,
                        "lines", new ArrayList<>(rows.subList(offset, Math.min(offset + 200, rows.size())))), actor);
                documents.confirm(document);
                documents.post(document, actor);
            }
        }
    }
}
