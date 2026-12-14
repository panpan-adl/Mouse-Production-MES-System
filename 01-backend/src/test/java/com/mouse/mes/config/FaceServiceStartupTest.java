package com.mouse.mes.config;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
class FaceServiceStartupTest {
    private void set(Object target,String name,Object value) throws Exception {
        Field field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);
    }
    private boolean probe(FaceServiceStartup runner) throws Exception {
        Method method=runner.getClass().getDeclaredMethod("ready");method.setAccessible(true);return (boolean)method.invoke(runner);
    }
    @Test void healthyServiceIsReusedWithoutProjectOrPython() throws Exception {
        checkResponse(200,"{\"status\":\"ready\",\"modelVersion\":\"test-model\"}",true);
    }
    @Test void rejectsWrongModel() throws Exception {
        checkResponse(200,"{\"status\":\"ready\",\"modelVersion\":\"old\"}",false);
    }
    @Test void rejectsUnhealthyHttpStatus() throws Exception {
        checkResponse(503,"{\"status\":\"ready\",\"modelVersion\":\"test-model\"}",false);
    }
    @Test void malformedResponseDoesNotAbortJavaStartup() throws Exception {
        checkResponse(200,"not-json",false);
    }
    private void checkResponse(int status,String body,boolean expected) throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/health",exchange->{byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(status,bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}});
        server.start();
        try {
            FaceServiceStartup runner=new FaceServiceStartup(new ObjectMapper());
            set(runner,"endpoint",URI.create("http://127.0.0.1:"+server.getAddress().getPort()));
            set(runner,"model","test-model");set(runner,"autoStart",false);
            assertEquals(expected,probe(runner));assertDoesNotThrow(()->runner.run(null));
        } finally { server.stop(0); }
    }
}
