package com.mouse.mes.service;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class MesReportApprovalUnitTest {
    @Test void repeatApprovalCannotProduceOrConsumeAgain(){
        var db=mock(JdbcTemplate.class);var tasks=mock(ProductionTaskService.class);var rules=mock(MesRulesService.class);
        when(db.queryForMap("SELECT * FROM mm_report_sheet WHERE id=? FOR UPDATE",29L)).thenReturn(Map.of("status","CONFIRMED"));
        var service=new MesReportService(db,tasks,rules);
        assertThrows(IllegalArgumentException.class,()->service.decide(29L,true,null,3L));
        verifyNoInteractions(tasks);verifyNoInteractions(rules);
    }
    @Test void onlyOriginalReporterCanResubmitRejectedSheet(){
        var db=mock(JdbcTemplate.class);var tasks=mock(ProductionTaskService.class);var rules=mock(MesRulesService.class);
        when(db.queryForMap("SELECT * FROM mm_report_sheet WHERE id=? FOR UPDATE",29L)).thenReturn(Map.of("status","REJECTED","reporter_id",4L));
        var service=new MesReportService(db,tasks,rules);
        assertThrows(IllegalArgumentException.class,()->service.resubmit(29L,99L,3));
        verify(db,never()).update(anyString(),any(Object[].class));verifyNoInteractions(tasks);
    }
}
