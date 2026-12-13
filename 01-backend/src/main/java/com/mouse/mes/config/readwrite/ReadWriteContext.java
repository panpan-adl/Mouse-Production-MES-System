package com.mouse.mes.config.readwrite;
public final class ReadWriteContext {
    private ReadWriteContext() { }
    static final ThreadLocal<Boolean> READ=ThreadLocal.withInitial(()->false);
    static final ThreadLocal<Boolean> PRIMARY=ThreadLocal.withInitial(()->false);
    static final ThreadLocal<String> REQUEST=ThreadLocal.withInitial(()->"startup");
    static final ThreadLocal<java.util.Set<String>> NODES=ThreadLocal.withInitial(java.util.LinkedHashSet::new);
    public static void clear(){READ.remove();PRIMARY.remove();REQUEST.remove();NODES.remove();}
    static boolean safeRead(String sql){
        if(sql==null)return false;
        String s=sql.strip().toUpperCase(java.util.Locale.ROOT);
        return s.matches("(?s)^SELECT\\b.*") && !s.contains("FOR UPDATE") && !s.contains("FOR SHARE")
            && !s.contains("LOCK IN SHARE MODE") && !s.contains("GET_LOCK") && !s.contains("LAST_INSERT_ID")
            && !s.contains("INTO OUTFILE") && !s.contains("INTO DUMPFILE") && !s.contains("@");
    }
}
