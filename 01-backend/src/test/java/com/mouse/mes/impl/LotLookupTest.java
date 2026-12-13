package com.mouse.mes.impl;

import com.mouse.mes.entity.Lot;
import com.mouse.mes.mapper.LotMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LotLookupTest {
    @Test void sharedBatchMustBeLookedUpWithTheMaterial(){
        var mapper=mock(LotMapper.class);var service=new LotServiceImpl();ReflectionTestUtils.setField(service,"lotMapper",mapper);
        var first=new Lot();first.setId(1L);first.setMaterialId(4L);first.setLotNo("第三批");
        var second=new Lot();second.setId(2L);second.setMaterialId(5L);second.setLotNo("第三批");
        when(mapper.findAll()).thenReturn(List.of(first,second));when(mapper.findByMaterialId(5L)).thenReturn(List.of(second));
        assertThrows(IllegalArgumentException.class,()->service.findByLotNo("第三批"));assertSame(second,service.findByLotNo("第三批",5L));
    }
}
