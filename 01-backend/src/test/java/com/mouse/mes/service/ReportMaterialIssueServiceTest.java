package com.mouse.mes.service;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReportMaterialIssueServiceTest {
    private JdbcTemplate db;
    private MesDocumentService documents;
    private ReportMaterialIssueService service;
    private final List<Map<String, Object>> drafts = new ArrayList<>();

    @BeforeEach void setup() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source);
        for (String ddl : List.of(
                "CREATE TABLE mm_guard(id BIGINT PRIMARY KEY)",
                "CREATE TABLE mm_task_context(task_id BIGINT,work_order_id BIGINT,operation_id BIGINT)",
                "CREATE TABLE mm_work_output(work_order_id BIGINT,operation_id BIGINT)",
                "CREATE TABLE mm_work_consumption(work_order_id BIGINT,operation_id BIGINT,material_id BIGINT,quantity_per_unit DECIMAL(18,6))",
                "CREATE TABLE mm_work_material(work_order_id BIGINT,material_id BIGINT)",
                "CREATE TABLE t_material(id BIGINT PRIMARY KEY,material_code VARCHAR(50),material_name VARCHAR(50),status INT)",
                "CREATE TABLE mm_line_stock(work_order_id BIGINT,material_id BIGINT,lot_id BIGINT,quantity DECIMAL(18,2))",
                "CREATE TABLE t_warehouse(id BIGINT PRIMARY KEY,warehouse_code VARCHAR(50),status INT)",
                "CREATE TABLE t_location(id BIGINT PRIMARY KEY,warehouse_id BIGINT,is_deleted INT,status VARCHAR(2))",
                "CREATE TABLE t_lot(id BIGINT PRIMARY KEY,material_id BIGINT,is_deleted INT,expire_date TIMESTAMP)",
                "CREATE TABLE t_inventory(id BIGINT PRIMARY KEY,warehouse_id BIGINT,material_id BIGINT,lot_id BIGINT,location_id BIGINT,is_deleted INT,quantity DECIMAL(18,2))",
                "CREATE TABLE posted_issue(id BIGINT PRIMARY KEY,warehouse_id BIGINT)")) db.execute(ddl);
        db.update("INSERT INTO mm_guard VALUES(1)");
        db.update("INSERT INTO mm_task_context VALUES(149,41,19)");
        db.update("INSERT INTO mm_work_output VALUES(41,19)");
        db.update("INSERT INTO t_warehouse VALUES(1,'RAW-1',1),(2,'RAW-2',1),(3,'WH-A100-LINE',1),(4,'DISABLED',0)");
        material(5, "2.0", true);
        documents = mock(MesDocumentService.class);
        var next = new AtomicLong();
        when(documents.create(anyMap(), eq(20L))).thenAnswer(call -> {
            Map<String, Object> draft = call.getArgument(0);
            drafts.add(draft);
            long id = next.incrementAndGet();
            db.update("INSERT INTO posted_issue VALUES(?,?)", id, draft.get("warehouse_id"));
            return id;
        });
        var proxy = new ProxyFactory(new ReportMaterialIssueService(db, documents));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
        service = (ReportMaterialIssueService) proxy.getProxy();
    }

    private void material(long id, String perUnit, boolean raw) {
        db.update("INSERT INTO t_material VALUES(?,?,?,1)", id, "MAT-" + id, "Material " + id);
        db.update("INSERT INTO mm_work_consumption VALUES(41,19,?,?)", id, new BigDecimal(perUnit));
        if (raw) db.update("INSERT INTO mm_work_material VALUES(41,?)", id);
    }

    private void stock(long id, long material, long warehouse, String quantity) {
        db.update("INSERT INTO t_lot VALUES(?,?,0,NULL)", id, material);
        db.update("INSERT INTO t_inventory VALUES(?,?,?,?,NULL,0,?)", id, warehouse, material, id, new BigDecimal(quantity));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> lines(int draft) {
        return (List<Map<String, Object>>) drafts.get(draft).get("lines");
    }

    @Test void allocatesOnlyThisReportsDemandAcrossWarehousesAndPreservesLots() {
        stock(1, 5, 1, "6");
        stock(2, 5, 2, "50");
        service.issueForReport(149, 5, 20);
        assertEquals(2, drafts.size());
        assertEquals(0, new BigDecimal("6").compareTo((BigDecimal) lines(0).get(0).get("quantity")));
        assertEquals(0, new BigDecimal("4").compareTo((BigDecimal) lines(1).get(0).get("quantity")));
        assertEquals(1L, lines(0).get(0).get("lot_id"));
        assertEquals(2L, lines(1).get(0).get("lot_id"));
        verify(documents).post(1, 20);
        verify(documents).post(2, 20);
    }

    @Test void existingManualIssuesAreUsedBeforeToppingUp() {
        stock(1, 5, 1, "50");
        db.update("INSERT INTO mm_line_stock VALUES(41,5,1,7)");
        service.issueForReport(149, 5, 20);
        assertEquals(0, new BigDecimal("3").compareTo((BigDecimal) lines(0).get(0).get("quantity")));
    }

    @Test void noDuplicateIssueWhenLineStockAlreadyCoversDemand() {
        stock(1, 5, 1, "50");
        db.update("INSERT INTO mm_line_stock VALUES(41,5,1,20)");
        service.issueForReport(149, 5, 20);
        service.issueForReport(149, 5, 20);
        verifyNoInteractions(documents);
    }

    @Test void shortageInLaterMaterialPostsNothing() {
        stock(1, 5, 1, "50");
        material(6, "1", true);
        var error = assertThrows(IllegalArgumentException.class, () -> service.issueForReport(149, 5, 20));
        assertTrue(error.getMessage().contains("MAT-6"));
        assertTrue(error.getMessage().contains("还缺 5"));
        verifyNoInteractions(documents);
    }

    @Test void excludesExpiredDeletedDisabledAndOtherWorkOrdersStock() {
        for (int i = 1; i <= 7; i++) stock(i, 5, i == 3 ? 3 : i == 4 ? 4 : 1, "100");
        db.update("UPDATE t_lot SET expire_date=DATEADD('DAY',-1,NOW()) WHERE id=1");
        db.update("UPDATE t_lot SET is_deleted=1 WHERE id=2");
        db.update("INSERT INTO t_location VALUES(10,1,0,'0'),(11,2,0,'1')");
        db.update("UPDATE t_inventory SET location_id=10 WHERE id=5");
        db.update("UPDATE t_inventory SET location_id=11 WHERE id=6");
        db.update("UPDATE t_inventory SET is_deleted=1 WHERE id=7");
        db.update("INSERT INTO mm_line_stock VALUES(99,5,3,100)");
        assertThrows(IllegalArgumentException.class, () -> service.issueForReport(149, 5, 20));
        verifyNoInteractions(documents);
    }

    @Test void ignoresExpiredLineStockAndUsesSoonestExpiringWarehouseLot() {
        stock(1, 5, 1, "100");
        stock(2, 5, 2, "100");
        stock(3, 5, 1, "100");
        db.update("UPDATE t_lot SET expire_date=DATEADD('DAY',-1,NOW()) WHERE id=1");
        db.update("INSERT INTO mm_line_stock VALUES(41,5,1,100)");
        db.update("UPDATE t_lot SET expire_date=DATEADD('DAY',1,NOW()) WHERE id=3");
        service.issueForReport(149, 5, 20);
        assertEquals(3L, lines(0).get(0).get("lot_id"));
    }

    @Test void neverPurchasesIntermediateOutputInsteadOfWaitingForPredecessor() {
        material(6, "1", false);
        stock(1, 5, 1, "100");
        stock(2, 6, 1, "100");
        var error = assertThrows(IllegalArgumentException.class, () -> service.issueForReport(149, 5, 20));
        assertTrue(error.getMessage().contains("前序产出不足"));
        verifyNoInteractions(documents);
    }

    @Test void rejectsUnrepresentableConsumptionAndMissingSnapshot() {
        db.update("UPDATE mm_work_consumption SET quantity_per_unit=0.001");
        assertThrows(IllegalArgumentException.class, () -> service.issueForReport(149, 1, 20));
        db.update("DELETE FROM mm_work_output");
        assertThrows(IllegalArgumentException.class, () -> service.issueForReport(149, 1, 20));
        verifyNoInteractions(documents);
    }

    @Test void rollsBackEarlierIssueWhenPostingAnotherWarehouseFails() {
        stock(1, 5, 1, "6");
        stock(2, 5, 2, "50");
        doAnswer(call -> {
            db.update("UPDATE t_inventory SET quantity=quantity-6 WHERE id=1");
            return null;
        }).when(documents).post(1, 20);
        doThrow(new IllegalArgumentException("posting failed")).when(documents).post(2, 20);
        assertThrows(IllegalArgumentException.class, () -> service.issueForReport(149, 5, 20));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM posted_issue", Integer.class));
        assertEquals(0, new BigDecimal("6").compareTo(db.queryForObject("SELECT quantity FROM t_inventory WHERE id=1", BigDecimal.class)));
    }
}
