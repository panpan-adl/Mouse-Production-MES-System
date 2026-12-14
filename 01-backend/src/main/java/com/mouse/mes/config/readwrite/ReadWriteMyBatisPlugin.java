package com.mouse.mes.config.readwrite;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.session.*;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
@Component
@ConditionalOnProperty(name="mes.readwrite.enabled",havingValue="true")
@Intercepts({@Signature(type=Executor.class,method="query",args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class}),
@Signature(type=Executor.class,method="update",args={MappedStatement.class,Object.class})})
public class ReadWriteMyBatisPlugin implements Interceptor {
    @Override public Object intercept(Invocation invocation)throws Throwable{
        MappedStatement statement=(MappedStatement)invocation.getArgs()[0];boolean before=ReadWriteContext.READ.get();
        ReadWriteContext.READ.set(statement.getSqlCommandType()==SqlCommandType.SELECT && ReadWriteContext.safeRead(statement.getBoundSql(invocation.getArgs()[1]).getSql()));
        try{return invocation.proceed();}finally{ReadWriteContext.READ.set(before);}
    }
}
