package com.mouse.mes.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductionTaskGateTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final MesRulesService rules = new MesRulesService(db, mock(MaintenanceService.class), null);

    private void context() {
        when(db.queryForList("SELECT * FROM mm_task_context WHERE task_id=?", 200L))
                .thenReturn(List.of(Map.of("work_order_id", 41L)));
    }

    @Test void unscheduledTaskCanProceedWithoutEquipmentOrShiftQueries() {
        context();
        when(db.queryForObject("SELECT COUNT(*) FROM mm_work_order WHERE id=? AND status='SCRAP_HOLD'", Long.class, 41L)).thenReturn(0L);
        when(db.queryForObject("SELECT COUNT(*) FROM mm_nc WHERE task_id=? AND status<>'CLOSED'", Long.class, 200L)).thenReturn(0L);
        assertDoesNotThrow(() -> rules.taskGate(200L));
        verify(db).queryForList("SELECT * FROM mm_task_context WHERE task_id=?", 200L);
        verify(db).queryForObject("SELECT COUNT(*) FROM mm_work_order WHERE id=? AND status='SCRAP_HOLD'", Long.class, 41L);
        verify(db).queryForObject("SELECT COUNT(*) FROM mm_nc WHERE task_id=? AND status<>'CLOSED'", Long.class, 200L);
        verifyNoMoreInteractions(db);
    }

    @Test void scrapHoldStillBlocksProduction() {
        context();
        when(db.queryForObject("SELECT COUNT(*) FROM mm_work_order WHERE id=? AND status='SCRAP_HOLD'", Long.class, 41L)).thenReturn(1L);
        assertThrows(IllegalArgumentException.class, () -> rules.taskGate(200L));
    }

    @Test void openNonconformityStillBlocksProduction() {
        context();
        when(db.queryForObject("SELECT COUNT(*) FROM mm_work_order WHERE id=? AND status='SCRAP_HOLD'", Long.class, 41L)).thenReturn(0L);
        when(db.queryForObject("SELECT COUNT(*) FROM mm_nc WHERE task_id=? AND status<>'CLOSED'", Long.class, 200L)).thenReturn(1L);
        assertThrows(IllegalArgumentException.class, () -> rules.taskGate(200L));
    }
}
