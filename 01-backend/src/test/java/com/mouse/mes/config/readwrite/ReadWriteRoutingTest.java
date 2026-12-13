package com.mouse.mes.config.readwrite;
import org.junit.jupiter.api.*;
import javax.sql.DataSource;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
class ReadWriteRoutingTest {
    DataSource primary,replica,routing;ReadWriteConfiguration config;
    @BeforeEach void setup() throws Exception {
        primary=mock(DataSource.class);replica=mock(DataSource.class);
        for(DataSource source:new DataSource[]{primary,replica}){
            Connection connection=mock(Connection.class);Statement statement=mock(Statement.class);ResultSet result=mock(ResultSet.class);
            when(source.getConnection()).thenReturn(connection);when(connection.createStatement()).thenReturn(statement);when(statement.executeQuery(anyString())).thenReturn(result);when(result.next()).thenReturn(true);
        }
        config=new ReadWriteConfiguration();routing=config.dataSource(primary,replica);config.ready();
    }
    @AfterEach void clear(){ReadWriteContext.clear();TransactionSynchronizationManager.clear();}
    @Test void ordinaryReadUsesReplica() throws Exception {ReadWriteContext.READ.set(true);routing.getConnection().close();verify(replica).getConnection();verify(primary,never()).getConnection();}
    @Test void writeUsesPrimary() throws Exception {routing.getConnection().close();verify(primary).getConnection();verify(replica,never()).getConnection();}
    @Test void activeTransactionAlwaysUsesPrimary() throws Exception {ReadWriteContext.READ.set(true);TransactionSynchronizationManager.setActualTransactionActive(true);routing.getConnection().close();verify(primary).getConnection();verify(replica,never()).getConnection();}
    @Test void mutationRequestPinsReadsToPrimary() throws Exception {ReadWriteContext.READ.set(true);ReadWriteContext.PRIMARY.set(true);routing.getConnection().close();verify(primary).getConnection();}
    @Test void startupReadsUsePrimary() throws Exception {routing=new ReadWriteConfiguration().dataSource(primary,replica);ReadWriteContext.READ.set(true);routing.getConnection().close();verify(primary).getConnection();}
    @Test void replicaFailureIsNotSilentlyMasked() throws Exception {ReadWriteContext.READ.set(true);when(replica.getConnection()).thenThrow(new SQLException("unavailable"));assertThrows(SQLException.class,()->routing.getConnection());verify(primary,never()).getConnection();}
    @Test void lockingAndSessionSqlStayPrimary(){assertTrue(ReadWriteContext.safeRead("SELECT\n* FROM t_order"));assertFalse(ReadWriteContext.safeRead("SELECT * FROM t_order FOR UPDATE"));assertFalse(ReadWriteContext.safeRead("SELECT LAST_INSERT_ID()"));assertFalse(ReadWriteContext.safeRead("SELECT @session_value"));assertFalse(ReadWriteContext.safeRead("WITH x AS (SELECT 1) SELECT * FROM x"));}
}
