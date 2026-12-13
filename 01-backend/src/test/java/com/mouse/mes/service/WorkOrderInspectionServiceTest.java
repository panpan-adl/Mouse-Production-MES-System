package com.mouse.mes.service;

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

class WorkOrderInspectionServiceTest {
    private JdbcTemplate db;
    private FoundationService foundation;
    private WorkOrderInspectionService service;
    @BeforeEach void setup()throws Exception{
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");db=new JdbcTemplate(source);
        for(String ddl:List.of(
            "CREATE TABLE mm_guard(id BIGINT PRIMARY KEY)",
            "CREATE TABLE mm_work_order(id BIGINT,plan_id BIGINT,status VARCHAR(30))",
            "CREATE TABLE t_production_plan(id BIGINT,product_name VARCHAR(100))",
            "CREATE TABLE t_production_task(id BIGINT,task_no VARCHAR(50),product_id BIGINT,product_name VARCHAR(100),quantity INT,task_status INT)",
            "CREATE TABLE mm_task_context(task_id BIGINT,work_order_id BIGINT,operation_id BIGINT,requires_qc INT,sequence_no INT)",
            "CREATE TABLE mm_operation(id BIGINT,name VARCHAR(100),route_id BIGINT)",
            "CREATE TABLE mm_route(id BIGINT,code VARCHAR(50))",
            "CREATE TABLE t_product(id BIGINT PRIMARY KEY,specification VARCHAR(100))",
            "CREATE TABLE mm_qc_template(id BIGINT AUTO_INCREMENT PRIMARY KEY,code VARCHAR(60) UNIQUE,name VARCHAR(100),product_id BIGINT,kind VARCHAR(30),version VARCHAR(30),operation_id BIGINT,phase VARCHAR(20))",
            "CREATE TABLE mm_qc_line(id BIGINT AUTO_INCREMENT PRIMARY KEY,template_id BIGINT,item_id BIGINT,UNIQUE(template_id,item_id))",
            "CREATE TABLE mm_qc_item(id BIGINT AUTO_INCREMENT PRIMARY KEY,code VARCHAR(60) UNIQUE,name VARCHAR(100),standard VARCHAR(500),data_type VARCHAR(20))",
            "CREATE TABLE mm_audit(actor_id BIGINT,resource VARCHAR(50),action VARCHAR(50),record_id BIGINT)",
            "CREATE TABLE saved_checks(task_id BIGINT)"))db.execute(ddl);
        db.update("INSERT INTO mm_guard VALUES(1)");db.update("INSERT INTO mm_work_order VALUES(41,50,'CREATED')");db.update("INSERT INTO t_production_plan VALUES(50,'Mouse')");
        db.update("INSERT INTO t_production_task VALUES(149,'MO-41-10',6,'Mouse',300,3)");db.update("INSERT INTO mm_task_context VALUES(149,41,19,1,10)");db.update("INSERT INTO mm_operation VALUES(19,'Whole production',14)");db.update("INSERT INTO mm_route VALUES(14,'SINGLE-PRODUCT-6')");
        db.update("INSERT INTO mm_qc_template(code,name,product_id,kind,version,operation_id,phase) VALUES('GENERAL','General',6,'PROCESS','1',NULL,'FINAL'),('OLD','Old station',6,'PROCESS','1',1,'FINAL'),('LATEST','Current station',6,'PROCESS','2',1,'FINAL'),('OTHER','Other product',7,'PROCESS','1',20,'FINAL')");
        db.update("INSERT INTO t_product VALUES(6,'Bluetooth, 2.4GHz and three DPI levels')");
        db.update("INSERT INTO mm_qc_item(id,name) VALUES(1,'Appearance'),(2,'Function'),(3,'Old gap'),(4,'Current gap'),(5,'Other product')");db.update("INSERT INTO mm_qc_line(template_id,item_id) VALUES(1,1),(1,2),(2,3),(3,4),(4,5)");
        foundation=mock(FoundationService.class);
        when(foundation.inspect(anyMap(),anyLong())).thenAnswer(call->{Map<String,Object> input=call.getArgument(0);db.update("INSERT INTO saved_checks VALUES(?)",input.get("source_id"));db.update("UPDATE t_production_task SET task_status=4 WHERE id=?",input.get("source_id"));return Map.of("status","RELEASED");});
        var proxy=new ProxyFactory(new WorkOrderInspectionService(db,foundation));proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),new AnnotationTransactionAttributeSource()));service=(WorkOrderInspectionService)proxy.getProxy();
    }
    @SuppressWarnings("unchecked") private List<Map<String,Object>> plan(){return (List<Map<String,Object>>)service.prepare(41,1).get("tasks");}
    @Test void generatesWholeTaskTemplateFromLatestConfiguredStandardsWithoutCreatingResults(){
        var tasks=plan();assertEquals(1,tasks.size());var items=(List<?>)tasks.get(0).get("items");assertEquals(3,items.size());
        var ids=items.stream().map(raw->((Number)((Map<?,?>)raw).get("id")).longValue()).toList();assertTrue(ids.containsAll(List.of(1L,2L,4L)));assertFalse(ids.contains(3L));assertFalse(ids.contains(5L));
        assertEquals(3,db.queryForObject("SELECT task_status FROM t_production_task WHERE id=149",Integer.class));verifyNoInteractions(foundation);
    }
    @Test void repeatedGenerationReusesTheExistingTemplate(){plan();plan();assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM mm_qc_template WHERE operation_id=19",Integer.class));}
    @Test void stationTaskOnlyInheritsGeneralStandardsWhenItHasNoDedicatedTemplate(){
        db.update("UPDATE mm_route SET code='STANDARD'");var items=(List<?>)plan().get(0).get("items");assertEquals(2,items.size());
    }
    @Test void generatesAndReusesProductChecklistWhenNoTemplateHasItems(){
        db.update("DELETE FROM mm_qc_line");
        var first=plan().get(0);
        var second=plan().get(0);
        assertEquals(first.get("template_id"),second.get("template_id"));
        List<?> items=(List<?>)first.get("items");
        assertEquals(2,items.size());
        assertTrue(items.stream().map(item->(Map<?,?>)item).anyMatch(item->
                String.valueOf(item.get("standard")).contains("Bluetooth, 2.4GHz and three DPI levels")));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM mm_qc_template WHERE operation_id=19",Integer.class));
        assertEquals(3,db.queryForObject("SELECT task_status FROM t_production_task WHERE id=149",Integer.class));
        verifyNoInteractions(foundation);
    }
    @Test void completedTaskIsNotGeneratedAgain(){db.update("UPDATE t_production_task SET task_status=4");assertTrue(plan().isEmpty());}
    @Test void submissionUsesTheTaskQuantityAndTheNormalQualityService()throws Exception{
        long template=((Number)plan().get(0).get("template_id")).longValue();var measurements=Map.of("1",Map.of("actual","measured","result","PASS"));
        service.inspect(41,Map.of("tasks",List.of(Map.of("task_id",149,"template_id",template,"qualified_quantity",290,"results",measurements))),1);
        verify(foundation).inspect(argThat(input->((Number)input.get("quantity")).intValue()==300&&input.get("source_type").equals("TASK")&&input.get("results").equals(measurements)),eq(1L));
    }
    @Test void foreignOrDuplicateTasksAreRejectedBeforeAnyResultIsSaved(){
        long template=((Number)plan().get(0).get("template_id")).longValue();var row=Map.of("task_id",149,"template_id",template,"qualified_quantity",300,"results",Map.of());
        assertThrows(IllegalArgumentException.class,()->service.inspect(41,Map.of("tasks",List.of(row,row)),1));assertThrows(IllegalArgumentException.class,()->service.inspect(41,Map.of("tasks",List.of(Map.of("task_id",999))),1));verifyNoInteractions(foundation);
    }
    @Test void failureOnAnotherTaskRollsBackEarlierQualityAndTaskChanges()throws Exception{
        long template=((Number)plan().get(0).get("template_id")).longValue();db.update("INSERT INTO t_production_task VALUES(150,'MO-41-20',6,'Mouse',300,3)");db.update("INSERT INTO mm_task_context VALUES(150,41,19,1,20)");
        doThrow(new IllegalArgumentException("missing measurement")).when(foundation).inspect(argThat(input->((Number)input.get("source_id")).longValue()==150),eq(1L));
        var rows=List.of(Map.of("task_id",149,"template_id",template,"qualified_quantity",300,"results",Map.of()),Map.of("task_id",150,"template_id",template,"qualified_quantity",300,"results",Map.of()));
        assertThrows(IllegalArgumentException.class,()->service.inspect(41,Map.of("tasks",rows),1));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM saved_checks",Integer.class));assertEquals(3,db.queryForObject("SELECT task_status FROM t_production_task WHERE id=149",Integer.class));
    }
}
