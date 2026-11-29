package com.mouse.mes.impl;

import com.mouse.mes.entity.PurchaseOrder;
import com.mouse.mes.mapper.PurchaseOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PurchaseOrderDeletionTest {
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final PurchaseOrderMapper mapper=mock(PurchaseOrderMapper.class);
    private final PurchaseOrderServiceImpl service=new PurchaseOrderServiceImpl();
    private final PurchaseOrder order=new PurchaseOrder();
    @BeforeEach void setup(){ReflectionTestUtils.setField(service,"ledgerDb",db);ReflectionTestUtils.setField(service,"purchaseOrderMapper",mapper);order.setId(61L);order.setStatus("APPROVED");when(mapper.findById(61L)).thenReturn(order);when(db.queryForObject(anyString(),eq(Long.class),eq(61L))).thenReturn(0L);}
    @Test void approvedUnreceivedOrderCanBeSoftDeletedAndItsDemandReopened(){service.delete(61L);assertEquals(1,order.getIsDeleted());assertEquals("CANCELLED",order.getStatus());verify(mapper).update(order);verify(db).update(contains("request_status='PURCHASE_REQUESTED'"),eq(61L));}
    @Test void receivedOrderCannotBeDeleted(){when(db.queryForObject(contains("received_quantity>0"),eq(Long.class),eq(61L))).thenReturn(1L);assertThrows(IllegalArgumentException.class,()->service.delete(61L));verify(mapper,never()).update(any());}
    @Test void activeReceiptDraftMustBeCancelledFirst(){when(db.queryForObject(contains("status<>'CANCELLED'"),eq(Long.class),eq(61L))).thenReturn(1L);assertThrows(IllegalArgumentException.class,()->service.delete(61L));verify(mapper,never()).update(any());}
    @Test void completedStatusAlwaysProtectsHistoricalReceipts(){order.setStatus("COMPLETED");assertThrows(IllegalArgumentException.class,()->service.delete(61L));verify(mapper,never()).update(any());}
}
