package com.mouse.mes.config;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LotSchemaConfigTest {
    @Test void replacesGlobalUniquenessAndExpandsBatchLengthInOneAlter(){
        var db=mock(JdbcTemplate.class);
        when(db.queryForList(anyString())).thenReturn(List.of(Map.of("index_name","lot_no","columns_list","lot_no")));
        when(db.queryForObject(anyString(),eq(Integer.class))).thenReturn(50);
        new LotSchemaConfig(db).run();
        verify(db).execute("ALTER TABLE t_lot DROP INDEX `lot_no`, ADD UNIQUE KEY uq_lot_material_no (material_id,lot_no), MODIFY COLUMN lot_no VARCHAR(64) NOT NULL COMMENT '物料批次号'");
    }
    @Test void runningMigrationAgainLeavesCorrectSchemaUntouched(){
        var db=mock(JdbcTemplate.class);
        when(db.queryForList(anyString())).thenReturn(List.of(Map.of("index_name","uq_lot_material_no","columns_list","material_id,lot_no")));
        when(db.queryForObject(anyString(),eq(Integer.class))).thenReturn(64);
        new LotSchemaConfig(db).run();verify(db,never()).execute(anyString());
    }
}
