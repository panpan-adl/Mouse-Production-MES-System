package com.mouse.mes.config.readwrite;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import java.sql.*;
import java.util.Map;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.aop.framework.ProxyFactory;
import org.aopalliance.intercept.MethodInterceptor;
@Configuration
@ConditionalOnProperty(name="mes.readwrite.enabled",havingValue="true")
public class ReadWriteConfiguration {
    private static final org.slf4j.Logger EVIDENCE = org.slf4j.LoggerFactory.getLogger("ReadWriteEvidence");
    private volatile boolean ready;
    @EventListener(ApplicationReadyEvent.class) public void ready(){ready=true;}
    @Bean(name="rwPrimary",destroyMethod="close") HikariDataSource primary(
        @Value("${mes.readwrite.primary.url}") String url,@Value("${mes.readwrite.username}") String user,
        @Value("${mes.readwrite.password}") String password){return pool(url,user,password,"rw-primary");}
    @Bean(name="rwReplica",destroyMethod="close") HikariDataSource replica(
        @Value("${mes.readwrite.replica.url}") String url,@Value("${mes.readwrite.username}") String user,
        @Value("${mes.readwrite.password}") String password){return pool(url,user,password,"rw-replica");}
    private HikariDataSource pool(String url,String user,String password,String name){
        HikariDataSource ds=new HikariDataSource();ds.setJdbcUrl(url);ds.setUsername(user);ds.setPassword(password);
        ds.setPoolName(name);ds.setMaximumPoolSize(5);ds.setMinimumIdle(1);ds.setConnectionTimeout(5000);return ds;
    }
    @Bean @Primary DataSource dataSource(@Qualifier("rwPrimary") DataSource primary,@Qualifier("rwReplica") DataSource replica){
        AbstractRoutingDataSource routing=new AbstractRoutingDataSource(){
            protected Object determineCurrentLookupKey(){
                return ready && ReadWriteContext.READ.get() && !ReadWriteContext.PRIMARY.get()
                    && !TransactionSynchronizationManager.isActualTransactionActive()?"replica":"primary";
            }
            @Override public Connection getConnection() throws SQLException {
                String route=(String)determineCurrentLookupKey();Connection connection=super.getConnection();
                if (!EVIDENCE.isInfoEnabled()) return connection;
                try(Statement s=connection.createStatement();ResultSet r=s.executeQuery("SELECT @@server_id,@@port,CONNECTION_ID(),DATABASE()")){
                    r.next();String node=route+":"+r.getInt(2);ReadWriteContext.NODES.get().add(node);
                    EVIDENCE.info("request={} route={} serverId={} port={} connectionId={} database={}",
                        ReadWriteContext.REQUEST.get(),route,r.getLong(1),r.getInt(2),r.getLong(3),r.getString(4));
                }catch(SQLException e){connection.close();throw e;}return connection;
            }
        };
        routing.setTargetDataSources(Map.of("primary",primary,"replica",replica));routing.setDefaultTargetDataSource(primary);
        routing.setLenientFallback(false);routing.afterPropertiesSet();return routing;
    }
    @Bean JdbcTemplate jdbcTemplate(DataSource dataSource){
        JdbcTemplate template=new JdbcTemplate(dataSource);ProxyFactory proxy=new ProxyFactory(template);proxy.setProxyTargetClass(true);
        proxy.addAdvice((MethodInterceptor) invocation->{
            boolean before=ReadWriteContext.READ.get();Object[] args=invocation.getArguments();
            boolean read=invocation.getMethod().getName().startsWith("query") && args.length>0
                && args[0] instanceof String && ReadWriteContext.safeRead((String)args[0]);
            ReadWriteContext.READ.set(read);
            try{return invocation.proceed();}finally{ReadWriteContext.READ.set(before);}
        });return (JdbcTemplate)proxy.getProxy();
    }
}
