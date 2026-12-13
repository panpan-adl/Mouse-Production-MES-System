package com.mouse.mes.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class MesWorkOrderGraphService {
    public record WorkOrder(long id, String code, String status) {}
    public record Task(long id, String code, int sequence, String operationCode, String operationName, int status) {}
    public record Snapshot(WorkOrder workOrder, List<Task> tasks, String importedAt) {}
    public record Comparison(Snapshot mysql, Snapshot neo4j, boolean matches) {}

    private final JdbcTemplate db;
    private final Neo4jKnowledgeStore graph;
    private final ObjectMapper json;

    public MesWorkOrderGraphService(JdbcTemplate db, Neo4jKnowledgeStore graph, ObjectMapper json) {
        this.db = db;
        this.graph = graph;
        this.json = json;
    }

    public List<WorkOrder> recentWorkOrders() {
        return db.query("""
                SELECT w.id, w.code, w.status FROM mm_work_order w
                ORDER BY EXISTS (SELECT 1 FROM mm_task_context c WHERE c.work_order_id = w.id) DESC, w.id DESC
                LIMIT 30
                """, (rs, row) -> new WorkOrder(rs.getLong("id"), rs.getString("code"), rs.getString("status")));
    }

    private Snapshot readMysql(String code) {
        if (code.isBlank() || code.length() > 80) {
            throw new IllegalArgumentException("请输入有效工单号（最多 80 字符）");
        }
        Snapshot result = db.query("""
                SELECT w.id, w.code, w.status, t.id AS task_id, t.task_no, t.task_status, c.sequence_no,
                       COALESCE(o.code, '') AS operation_code, COALESCE(o.name, '') AS operation_name
                FROM mm_work_order w
                LEFT JOIN mm_task_context c ON c.work_order_id = w.id
                LEFT JOIN t_production_task t ON t.id = c.task_id
                LEFT JOIN mm_operation o ON o.id = c.operation_id
                WHERE w.code = ?
                ORDER BY c.sequence_no, t.id
                """, rs -> {
            if (!rs.next()) return null;
            WorkOrder order = new WorkOrder(rs.getLong("id"), rs.getString("code"), rs.getString("status"));
            List<Task> tasks = new ArrayList<>();
            do {
                long taskId = rs.getLong("task_id");
                if (!rs.wasNull()) {
                    tasks.add(new Task(taskId, rs.getString("task_no"), rs.getInt("sequence_no"),
                            rs.getString("operation_code"), rs.getString("operation_name"), rs.getInt("task_status")));
                }
            } while (rs.next());
            return new Snapshot(order, List.copyOf(tasks), null);
        }, code);
        if (result == null) throw new IllegalArgumentException("MySQL 中找不到此工单");
        return result;
    }

    public Comparison inspect(String code) {
        return compare(readMysql(code.strip()));
    }

    public synchronized Comparison importWorkOrder(String code) {
        Snapshot source = readMysql(code.strip());
        graph.query("""
                CREATE CONSTRAINT mm_mes_work_order_code IF NOT EXISTS
                FOR (w:MMMesWorkOrder) REQUIRE w.code IS UNIQUE
                """, Map.of());
        // Update the root first to serialize writes to this work order. Replace its owned tasks in one transaction.
        graph.query("""
                MERGE (w:MMMesWorkOrder {code: $order.code})
                SET w.sourceId = $order.id, w.status = $order.status, w.importedAt = toString(datetime())
                WITH w
                OPTIONAL MATCH (w)-[:MM_MES_HAS_TASK]->(old:MMMesOperationTask)
                WITH w, collect(DISTINCT old) AS previousTasks
                FOREACH (old IN previousTasks | DETACH DELETE old)
                FOREACH (task IN $tasks |
                    CREATE (w)-[:MM_MES_HAS_TASK]->(t:MMMesOperationTask)
                    SET t += task)
                RETURN w.code
                """, Map.of("order", source.workOrder(), "tasks", source.tasks()));
        return compare(source);
    }

    private Comparison compare(Snapshot source) {
        JsonNode rows = graph.query("""
                MATCH (w:MMMesWorkOrder {code: $code})
                OPTIONAL MATCH (w)-[:MM_MES_HAS_TASK]->(t:MMMesOperationTask)
                WITH w, t ORDER BY t.sequence, t.id
                RETURN w{.code, .status, id: w.sourceId}, collect(properties(t)), w.importedAt
                """, Map.of("code", source.workOrder().code()));
        if (rows.isEmpty()) return new Comparison(source, null, false);
        JsonNode row = rows.get(0);
        List<Task> tasks = new ArrayList<>();
        row.get(1).forEach(task -> tasks.add(json.convertValue(task, Task.class)));
        Snapshot imported = new Snapshot(json.convertValue(row.get(0), WorkOrder.class), List.copyOf(tasks), row.get(2).asText());
        return new Comparison(source, imported,
                source.workOrder().equals(imported.workOrder()) && source.tasks().equals(imported.tasks()));
    }
}
