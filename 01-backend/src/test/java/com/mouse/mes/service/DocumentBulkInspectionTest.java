package com.mouse.mes.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DocumentBulkInspectionTest {
    private JdbcTemplate db;
    private MesDocumentService service;
    @BeforeEach void setup(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");db=new JdbcTemplate(source);
        for(String ddl:List.of(
            "CREATE TABLE mm_guard(id BIGINT PRIMARY KEY)",
            "CREATE TABLE mm_document(id BIGINT,kind VARCHAR(30),status VARCHAR(30))",
            "CREATE TABLE mm_document_line(id BIGINT,document_id BIGINT,material_id BIGINT,quantity DECIMAL(18,2))",
            "CREATE TABLE mm_qc_template(id BIGINT,product_id BIGINT,kind VARCHAR(30))",
            "CREATE TABLE mm_bom(id BIGINT,product_id BIGINT)",
            "CREATE TABLE mm_bom_line(bom_id BIGINT,material_id BIGINT)",
            "CREATE TABLE mm_qc_item(id BIGINT,name VARCHAR(100),data_type VARCHAR(30),lower_limit DECIMAL(18,2),upper_limit DECIMAL(18,2))",
            "CREATE TABLE mm_qc_line(template_id BIGINT,item_id BIGINT)",
            "CREATE TABLE mm_document_check(id BIGINT AUTO_INCREMENT PRIMARY KEY,line_id BIGINT,template_id BIGINT,quantity DECIMAL(18,2),qualified_quantity DECIMAL(18,2),results TEXT,status VARCHAR(30),actor_id BIGINT)"))db.execute(ddl);
        db.update("INSERT INTO mm_guard VALUES(1)");db.update("INSERT INTO mm_document VALUES(177,'PURCHASE_RECEIPT','CONFIRMED')");
        db.update("INSERT INTO mm_qc_template VALUES(1,6,'INCOMING')");db.update("INSERT INTO mm_bom VALUES(10,6)");
        db.update("INSERT INTO mm_qc_item VALUES(1,'Size','NUMBER',0,10),(2,'Appearance','TEXT',NULL,NULL)");db.update("INSERT INTO mm_qc_line VALUES(1,1),(1,2)");
        for(int i=1;i<=10;i++){db.update("INSERT INTO mm_document_line VALUES(?,177,?,100)",i,i);db.update("INSERT INTO mm_bom_line VALUES(10,?)",i);}
        var target=new MesDocumentService(db,mock(MesRulesService.class),mock(StockInService.class),mock(StockOutService.class),mock(LineStockService.class),new ObjectMapper());
        var proxy=new ProxyFactory(target);proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),new AnnotationTransactionAttributeSource()));service=(MesDocumentService)proxy.getProxy();
    }
    private Map<String,Object> input(){var selected=new ArrayList<Map<String,Object>>();for(int i=1;i<=10;i++)selected.add(new LinkedHashMap<>(Map.of("line_id",i,"qualified_quantity",100)));return new LinkedHashMap<>(Map.of("template_id",1,"results",Map.of("1",Map.of("actual","5","result","PASS"),"2",Map.of("actual","checked","result","PASS")),"lines",selected));}
    @SuppressWarnings("unchecked") private List<Map<String,Object>> rows(Map<String,Object> body){return (List<Map<String,Object>>)body.get("lines");}
    @Test void oneSubmissionWritesTenSeparateQualityRecordsWithTheInspector()throws Exception{
        assertEquals(10,service.inspectDocument(177,input(),42));assertEquals(10,db.queryForObject("SELECT COUNT(*) FROM mm_document_check WHERE status='RELEASED' AND actor_id=42",Integer.class));assertEquals(10,db.queryForObject("SELECT COUNT(DISTINCT line_id) FROM mm_document_check",Integer.class));
    }
    @Test void supportsOnlySelectedRemainingBatches()throws Exception{
        var input=input();input.put("lines",rows(input).subList(1,10));assertEquals(9,service.inspectDocument(177,input,42));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_document_check WHERE line_id=1",Integer.class));
    }
    @Test void badLastQuantityRollsBackEveryEarlierResult(){
        var input=input();rows(input).get(9).put("qualified_quantity",101);assertThrows(IllegalArgumentException.class,()->service.inspectDocument(177,input,42));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_document_check",Integer.class));
    }
    @Test void numericFailureCannotBeOverriddenBySelectingPass()throws Exception{
        var input=input();input.put("results",Map.of("1",Map.of("actual","11","result","PASS"),"2",Map.of("actual","checked","result","PASS")));service.inspectDocument(177,input,42);assertEquals(10,db.queryForObject("SELECT COUNT(*) FROM mm_document_check WHERE status='BLOCKED'",Integer.class));
    }
    @Test void perMaterialQualifiedQuantityCanBlockOnlyThatMaterial()throws Exception{
        var input=input();rows(input).get(0).put("qualified_quantity",90);service.inspectDocument(177,input,42);assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM mm_document_check WHERE status='BLOCKED'",Integer.class));assertEquals(9,db.queryForObject("SELECT COUNT(*) FROM mm_document_check WHERE status='RELEASED'",Integer.class));
    }
    @Test void rejectsDuplicateAndForeignDocumentLines(){
        var duplicate=input();rows(duplicate).get(9).put("line_id",1);assertThrows(IllegalArgumentException.class,()->service.inspectDocument(177,duplicate,42));
        var foreign=input();db.update("UPDATE mm_document_line SET document_id=178 WHERE id=10");assertThrows(IllegalArgumentException.class,()->service.inspectDocument(177,foreign,42));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_document_check",Integer.class));
    }
    @Test void refusesPostedDocumentsAndIncompleteMeasurements(){
        db.update("UPDATE mm_document SET status='POSTED'");assertThrows(IllegalArgumentException.class,()->service.inspectDocument(177,input(),42));
        db.update("UPDATE mm_document SET status='CONFIRMED'");var input=input();input.put("results",Map.of("1",Map.of("actual","5","result","PASS")));assertThrows(IllegalArgumentException.class,()->service.inspectDocument(177,input,42));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_document_check",Integer.class));
    }
    @Test void unsuitableTemplateOnLaterMaterialRollsBackTheWholeSubmission(){
        db.update("DELETE FROM mm_bom_line WHERE material_id=10");assertThrows(IllegalArgumentException.class,()->service.inspectDocument(177,input(),42));assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM mm_document_check",Integer.class));
    }
}
