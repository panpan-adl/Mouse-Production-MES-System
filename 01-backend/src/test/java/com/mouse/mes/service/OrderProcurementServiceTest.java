package com.mouse.mes.service;

import com.mouse.mes.entity.PurchaseOrder;
import com.mouse.mes.entity.PurchaseOrderItem;
import com.mouse.mes.dto.PurchaseOrderRequest;
import java.math.BigDecimal;
import java.util.*;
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

class OrderProcurementServiceTest {
    private JdbcTemplate db;
    private FoundationService foundation;
    private PurchaseOrderService purchases;
    private OrderProcurementService service;
    @BeforeEach void setup() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        db=new JdbcTemplate(source);
        for(String ddl:List.of(
            "CREATE TABLE mm_guard(id BIGINT PRIMARY KEY)",
            "CREATE TABLE t_order(id BIGINT,order_no VARCHAR(50),product_name VARCHAR(100),quantity DECIMAL(18,2),order_status INT,deleted INT)",
            "CREATE TABLE t_production_plan(id BIGINT,order_id BIGINT,product_name VARCHAR(100))",
            "CREATE TABLE mm_work_order(id BIGINT,plan_id BIGINT,quantity DECIMAL(18,2),status VARCHAR(30))",
            "CREATE TABLE mm_work_material(work_order_id BIGINT,material_id BIGINT,required_quantity DECIMAL(18,2))",
            "CREATE TABLE mm_line_movement(work_order_id BIGINT,material_id BIGINT,quantity DECIMAL(18,2),kind VARCHAR(30))",
            "CREATE TABLE t_material(id BIGINT,material_code VARCHAR(50),material_name VARCHAR(50),unit VARCHAR(10),status INT)",
            "CREATE TABLE t_inventory(material_id BIGINT,warehouse_id BIGINT,lot_id BIGINT,location_id BIGINT,quantity DECIMAL(18,2),is_deleted INT)",
            "CREATE TABLE t_warehouse(id BIGINT,warehouse_code VARCHAR(50),status INT)",
            "CREATE TABLE t_lot(id BIGINT,material_id BIGINT,is_deleted INT,expire_date TIMESTAMP)",
            "CREATE TABLE t_location(id BIGINT,warehouse_id BIGINT,is_deleted INT,status VARCHAR(2))",
            "CREATE TABLE t_purchase_order(id BIGINT,po_no VARCHAR(50),status VARCHAR(30),is_deleted INT)",
            "CREATE TABLE t_purchase_order_item(po_id BIGINT,material_id BIGINT,quantity DECIMAL(18,2),received_quantity DECIMAL(18,2))",
            "CREATE TABLE mm_order_procurement(po_id BIGINT PRIMARY KEY,order_id BIGINT,actor_id BIGINT)",
            "CREATE TABLE mm_purchase_request_order(request_id BIGINT,po_id BIGINT)",
            "CREATE TABLE t_material_request(id BIGINT,source_task_id BIGINT)",
            "CREATE TABLE t_production_task(id BIGINT,plan_id BIGINT)",
            "CREATE TABLE t_product(id BIGINT,product_name VARCHAR(100))",
            "CREATE TABLE mm_bom(id BIGINT,product_id BIGINT)",
            "CREATE TABLE mm_audit(actor_id BIGINT,resource VARCHAR(100),action VARCHAR(100),record_id BIGINT)"))db.execute(ddl);
        db.update("INSERT INTO mm_guard VALUES(1)");
        db.update("INSERT INTO t_order VALUES(44,'SO-1','Mouse',300,2,0)");
        db.update("INSERT INTO t_production_plan VALUES(50,44,'Mouse')");
        db.update("INSERT INTO mm_work_order VALUES(41,50,300,'CREATED')");
        db.update("INSERT INTO t_material VALUES(2,'TOP','Top','pcs',1),(3,'BOTTOM','Bottom','pcs',1),(10,'SCREW','Screw','pcs',1)");
        db.update("INSERT INTO mm_work_material VALUES(41,2,300),(41,3,300),(41,10,1200)");
        db.update("INSERT INTO t_warehouse VALUES(1,'RAW',1),(2,'WH-A100-LINE',1)");
        db.update("INSERT INTO t_lot VALUES(1,2,0,NULL),(2,10,0,NULL)");
        db.update("INSERT INTO t_inventory VALUES(2,1,1,NULL,300,0),(10,1,2,NULL,100,0)");
        db.update("INSERT INTO t_purchase_order VALUES(61,'PO-MR-30','APPROVED',0)");
        db.update("INSERT INTO t_purchase_order_item VALUES(61,10,200,0)");
        db.update("INSERT INTO mm_purchase_request_order VALUES(30,61)");
        db.update("INSERT INTO t_material_request VALUES(30,149)");
        db.update("INSERT INTO t_production_task VALUES(149,50)");
        db.update("INSERT INTO t_product VALUES(6,'Mouse')");
        db.update("INSERT INTO mm_bom VALUES(10,6),(11,6)");
        foundation=mock(FoundationService.class);purchases=mock(PurchaseOrderService.class);
        when(purchases.create(any(PurchaseOrderRequest.class))).thenAnswer(call->{
            PurchaseOrderRequest input=call.getArgument(0);
            db.update("INSERT INTO t_purchase_order VALUES(100,?,'DRAFT',0)",input.getPoNo());
            for(var item:input.getItems())db.update("INSERT INTO t_purchase_order_item VALUES(100,?,?,0)",item.getMaterialId(),item.getQuantity());
            var created=new PurchaseOrder();created.setId(100L);created.setItems(input.getItems());return created;
        });
        var proxy=new ProxyFactory(new OrderProcurementService(db,foundation,purchases));proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),new AnnotationTransactionAttributeSource()));
        service=(OrderProcurementService)proxy.getProxy();
    }
    @SuppressWarnings("unchecked") private List<Map<String,Object>> lines(Long bom){return (List<Map<String,Object>>)service.preview(44,bom).get("lines");}
    private BigDecimal shortage(List<Map<String,Object>> rows,long id){return (BigDecimal)rows.stream().filter(r->((Number)r.get("material_id")).longValue()==id).findFirst().orElseThrow().get("shortage_quantity");}
    private OrderProcurementService.CreateRequest input(){
        var items=new ArrayList<PurchaseOrderItem>();for(var row:lines(null))if(((BigDecimal)row.get("shortage_quantity")).signum()>0){var item=new PurchaseOrderItem();item.setMaterialId(((Number)row.get("material_id")).longValue());item.setQuantity((BigDecimal)row.get("shortage_quantity"));item.setUnitPrice(BigDecimal.TEN);items.add(item);}
        return new OrderProcurementService.CreateRequest(11L,null,null,items);
    }
    @Test void deductsReceivedInventoryAndExistingSingleMaterialPurchases(){
        var rows=lines(null);assertEquals(0,shortage(rows,2).compareTo(BigDecimal.ZERO));assertEquals(0,shortage(rows,3).compareTo(new BigDecimal("300")));assertEquals(0,shortage(rows,10).compareTo(new BigDecimal("900")));
    }
    @Test void createsOneDraftForAllShortagesAndRejectsDuplicateRetry(){
        var input=input();var created=service.create(44,input,1);
        assertEquals(2,created.getItems().size());assertTrue(lines(null).stream().allMatch(r->((BigDecimal)r.get("shortage_quantity")).signum()==0));
        assertThrows(IllegalArgumentException.class,()->service.create(44,input,1));verify(purchases,times(1)).create(any(PurchaseOrderRequest.class));
    }
    @Test void stalePreviewAndTamperedQuantityCannotCreateAnOrder(){
        var input=input();db.update("UPDATE t_inventory SET quantity=200 WHERE material_id=10");
        assertThrows(IllegalArgumentException.class,()->service.create(44,input,1));verifyNoInteractions(purchases);
    }
    @Test void alreadyIssuedMaterialsAreNotPurchasedAgain(){
        db.update("INSERT INTO mm_line_movement VALUES(41,3,120,'LINE_ISSUE'),(41,3,-20,'LINE_RETURN')");
        assertEquals(0,shortage(lines(null),3).compareTo(new BigDecimal("200")));
    }
    @Test void deletedOrCancelledPurchasesDoNotCoverDemand(){
        db.update("UPDATE t_purchase_order SET is_deleted=1");assertEquals(0,shortage(lines(null),10).compareTo(new BigDecimal("1100")));
        db.update("UPDATE t_purchase_order SET is_deleted=0,status='CANCELLED'");assertEquals(0,shortage(lines(null),10).compareTo(new BigDecimal("1100")));
    }
    @Test void expiredAndLineWarehouseStockIsNotAvailableForPurchaseCalculation(){
        db.update("UPDATE t_lot SET expire_date=DATEADD('DAY',-1,NOW()) WHERE id=1");
        db.update("INSERT INTO t_inventory VALUES(2,2,1,NULL,500,0)");assertEquals(0,shortage(lines(null),2).compareTo(new BigDecimal("300")));
    }
    @Test void unplannedQuantityRequiresExplicitBomAndAddsOnlyTheUncoveredAmount(){
        db.update("UPDATE t_order SET quantity=500");assertThrows(IllegalArgumentException.class,()->lines(null));
        when(foundation.expand(10L,new BigDecimal("200.00"))).thenReturn(List.of(Map.of("id",3L,"required_quantity",new BigDecimal("200"))));
        assertEquals(0,shortage(lines(10L),3).compareTo(new BigDecimal("500")));
    }
    @Test void failedDraftCreationRollsBackItsWrites(){
        var input=input();when(purchases.create(any(PurchaseOrderRequest.class))).thenAnswer(call->{db.update("INSERT INTO t_purchase_order VALUES(100,'FAIL','DRAFT',0)");throw new IllegalArgumentException("failed");});
        assertThrows(IllegalArgumentException.class,()->service.create(44,input,1));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM t_purchase_order WHERE id=100",Integer.class));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_order_procurement",Integer.class));
    }
}
