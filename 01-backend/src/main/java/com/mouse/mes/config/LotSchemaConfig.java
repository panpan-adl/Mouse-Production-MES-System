package com.mouse.mes.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A supplier batch may cover several materials; a lot ID always identifies one material. */
@Component
public class LotSchemaConfig implements CommandLineRunner {
    private final JdbcTemplate db;
    public LotSchemaConfig(JdbcTemplate db) { this.db=db; }

    @Override public void run(String... args) {
        var indexes=db.queryForList("SELECT index_name,GROUP_CONCAT(column_name ORDER BY seq_in_index) columns_list FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='t_lot' AND non_unique=0 AND index_name<>'PRIMARY' GROUP BY index_name");
        List<String> changes=new ArrayList<>();
        boolean materialScoped=false;
        for(var index:indexes) {
            String columns=String.valueOf(index.get("columns_list"));
            if(columns.equals("lot_no")) changes.add("DROP INDEX `"+index.get("index_name").toString().replace("`","``")+"`");
            if(columns.equals("material_id,lot_no")||columns.equals("lot_no,material_id")) materialScoped=true;
        }
        if(!materialScoped) changes.add("ADD UNIQUE KEY uq_lot_material_no (material_id,lot_no)");
        Integer length=db.queryForObject("SELECT character_maximum_length FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='t_lot' AND column_name='lot_no'",Integer.class);
        if(length!=null&&length<64) changes.add("MODIFY COLUMN lot_no VARCHAR(64) NOT NULL COMMENT '物料批次号'");
        // One ALTER replaces the old uniqueness boundary without a window lacking protection.
        if(!changes.isEmpty()) db.execute("ALTER TABLE t_lot "+String.join(", ",changes));
    }
}
