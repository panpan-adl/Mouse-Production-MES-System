package com.mouse.mes.impl;
import com.mouse.mes.entity.PurchaseOrderItem;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
class PurchaseMoneyUnitTest {
    private PurchaseOrderItem item(String quantity,String price){var i=new PurchaseOrderItem();i.setMaterialId(1L);i.setQuantity(new BigDecimal(quantity));i.setUnitPrice(new BigDecimal(price));i.setAmount(new BigDecimal("99999"));return i;}
    @Test void calculatesCentsAndIgnoresForgedClientTotals(){
        var service=new PurchaseOrderServiceImpl();
        BigDecimal total=ReflectionTestUtils.invokeMethod(service,"resolveTotalAmount",new BigDecimal("99999"),List.of(item("3","1.25"),item("3","0.01")));
        assertEquals(new BigDecimal("3.78"),total);
    }
    @Test void rejectsNegativeAndSubCentPrice(){
        var service=new PurchaseOrderServiceImpl();
        for(String price:List.of("-0.01","1.234"))assertThrows(IllegalArgumentException.class,()->ReflectionTestUtils.invokeMethod(service,"validateItem",item("3",price)));
    }
}
