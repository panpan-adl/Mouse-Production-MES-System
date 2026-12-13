package com.mouse.mes.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MaterialScopedLotTest {
    private JdbcTemplate db;
    private MesDocumentService service;
    @BeforeEach void setup(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");db=new JdbcTemplate(source);
        for(String ddl:List.of(
            "CREATE TABLE mm_guard(id BIGINT PRIMARY KEY)",
            "CREATE TABLE t_warehouse(id BIGINT,status INT,warehouse_code VARCHAR(50))",
            "CREATE TABLE t_location(id BIGINT,warehouse_id BIGINT,is_deleted INT,status VARCHAR(2))",
            "CREATE TABLE t_lot(id BIGINT AUTO_INCREMENT PRIMARY KEY,material_id BIGINT,lot_no VARCHAR(64),production_date TIMESTAMP,UNIQUE(material_id,lot_no))",
            "CREATE TABLE mm_document(id BIGINT AUTO_INCREMENT PRIMARY KEY,code VARCHAR(80) UNIQUE,kind VARCHAR(32),source_id BIGINT,warehouse_id BIGINT,reason VARCHAR(500),actor_id BIGINT,status VARCHAR(20) DEFAULT 'DRAFT',name VARCHAR(100),business_date DATE)",
            "CREATE TABLE mm_document_line(id BIGINT AUTO_INCREMENT PRIMARY KEY,document_id BIGINT,material_id BIGINT,lot_id BIGINT,location_id BIGINT,quantity DECIMAL(18,2),source_line_id BIGINT,input_unit_id BIGINT,entered_quantity DECIMAL(18,6))",
            "CREATE TABLE t_purchase_order(id BIGINT,is_deleted INT,status VARCHAR(30))",
            "CREATE TABLE t_purchase_order_item(po_id BIGINT,material_id BIGINT,quantity DECIMAL(18,2),received_quantity DECIMAL(18,2))"))db.execute(ddl);
        db.update("INSERT INTO mm_guard VALUES(1)");db.update("INSERT INTO t_warehouse VALUES(15,1,'RAW')");db.update("INSERT INTO t_location VALUES(16,15,0,'1')");db.update("INSERT INTO t_purchase_order VALUES(63,0,'APPROVED')");
        for(int material=1;material<=10;material++)db.update("INSERT INTO t_purchase_order_item VALUES(63,?,100,0)",material);
        var rules=mock(MesRulesService.class);var next=new AtomicInteger();when(rules.nextCode(anyString())).thenAnswer(call->"PR-"+next.incrementAndGet());when(rules.convert(anyLong(),anyLong(),any(BigDecimal.class))).thenAnswer(call->call.getArgument(2));
        var target=new MesDocumentService(db,rules,mock(StockInService.class),mock(StockOutService.class),mock(LineStockService.class),new ObjectMapper());
        var proxy=new ProxyFactory(target);proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),new AnnotationTransactionAttributeSource()));service=(MesDocumentService)proxy.getProxy();
    }
    private Map<String,Object> body(String batch,int count,int quantity){var rows=new ArrayList<Map<String,Object>>();for(int material=1;material<=count;material++)rows.add(new LinkedHashMap<>(Map.of("material_id",material,"lot_no",batch,"location_id",16,"quantity",quantity)));return Map.of("kind","PURCHASE_RECEIPT","source_id",63,"warehouse_id",15,"lines",rows);}
    @Test void tenMaterialsShareOneSupplierBatchWithoutSharingLotIds(){
        long document=service.create(body("第三批",10,100),1);
        assertEquals(10,db.queryForObject("SELECT COUNT(*) FROM mm_document_line WHERE document_id=?",Integer.class,document));
        assertEquals(10,db.queryForObject("SELECT COUNT(DISTINCT id) FROM t_lot WHERE lot_no='第三批'",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_document_line l JOIN t_lot b ON b.id=l.lot_id WHERE l.material_id<>b.material_id",Integer.class));
    }
    @Test void sameMaterialAndBatchReuseTheLotOnPartialReceipts(){
        service.create(body("BATCH-1",1,40),1);service.create(body("BATCH-1",1,60),1);
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM t_lot",Integer.class));assertEquals(1,db.queryForObject("SELECT COUNT(DISTINCT lot_id) FROM mm_document_line",Integer.class));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update("INSERT INTO t_lot(material_id,lot_no) VALUES(1,'BATCH-1')"));
    }
    @Test void invalidLaterMaterialRollsBackAllTenLinesAndLots(){
        db.update("UPDATE t_purchase_order_item SET quantity=50 WHERE material_id=10");
        var failure=assertThrows(IllegalArgumentException.class,()->service.create(body("SHARED",10,100),1));
        assertTrue(failure.getMessage().contains("采购剩余量"));
        for(String table:List.of("t_lot","mm_document","mm_document_line"))assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class));
    }
    @Test void documentedSixtyFourCharacterBatchIsSupported(){
        service.create(body("B".repeat(64),2,100),1);
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM t_lot",Integer.class));
        assertThrows(IllegalArgumentException.class,()->service.create(body("B".repeat(65),2,100),1));
    }
}
