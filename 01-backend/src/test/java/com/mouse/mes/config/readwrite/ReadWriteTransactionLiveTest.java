package com.mouse.mes.config.readwrite;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
@EnabledIfEnvironmentVariable(named="MES_RW_LIVE_TEST",matches="true")
class ReadWriteTransactionLiveTest {
    @Test void partialWriteIsRolledBackAndReadsStayOnSource() throws Exception {
        var state=new ObjectMapper().readTree(Path.of("../.runtime/readwrite/state.json").toFile());
        assertEquals("mouse_mes_rw_lab",state.path("database").asText());
        ReadWriteConfiguration config=new ReadWriteConfiguration();String password=state.path("appPassword").asText();
        var primary=config.primary("jdbc:mysql://127.0.0.1:3306/mouse_mes_rw_lab?useSSL=false&allowPublicKeyRetrieval=true","mes_rw_app",password);
        var replica=config.replica("jdbc:mysql://127.0.0.1:3307/mouse_mes_rw_lab?useSSL=false&allowPublicKeyRetrieval=true","mes_rw_app",password);
        try {
            var source=config.dataSource(primary,replica);config.ready();JdbcTemplate db=config.jdbcTemplate(source);
            db.execute("CREATE TABLE IF NOT EXISTS rw_transaction_probe(id VARCHAR(36) PRIMARY KEY, value INT)");
            String id=java.util.UUID.randomUUID().toString();var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
            assertThrows(IllegalStateException.class,()->tx.execute(status->{
                db.update("INSERT INTO rw_transaction_probe VALUES(?,?)",id,7);
                assertEquals(3306,db.queryForObject("SELECT @@port",Integer.class));
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM rw_transaction_probe WHERE id=?",Integer.class,id));
                throw new IllegalStateException("controlled rollback");
            }));
            ReadWriteContext.PRIMARY.set(true);assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM rw_transaction_probe WHERE id=?",Integer.class,id));
        } finally {ReadWriteContext.clear();primary.close();replica.close();}
    }
}
