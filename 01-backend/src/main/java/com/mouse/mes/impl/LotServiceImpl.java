package com.mouse.mes.impl;

import com.mouse.mes.entity.Lot;
import com.mouse.mes.mapper.LotMapper;
import com.mouse.mes.service.LotService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

@Service
public class LotServiceImpl implements LotService {

    @Autowired
    private LotMapper lotMapper;

    @Override
    public List<Lot> findAll() {
        return lotMapper.findAll();
    }

    @Override
    public Lot findById(Long id) {
        return lotMapper.findById(id);
    }

    @Override
    public Lot findByLotNo(String lotNo) {
        return findByLotNo(lotNo,null);
    }

    @Override
    public Lot findByLotNo(String lotNo, Long materialId) {
        List<Lot> lots=materialId==null?lotMapper.findAll():lotMapper.findByMaterialId(materialId);
        var matches=lots.stream().filter(lot->java.util.Objects.equals(lotNo,lot.getLotNo())).toList();
        if(matches.size()>1)throw new IllegalArgumentException("该批次号对应多种物料，请同时指定物料编号");
        return matches.isEmpty()?null:matches.get(0);
    }

    @Override
    public Lot create(Lot lot) {
        lot.setCreatedAt(new Date());
        lot.setUpdatedAt(new Date());
        lot.setIsDeleted(0);
        lotMapper.insert(lot);
        return lot;
    }

    @Override
    public Lot update(Lot lot) {
        lot.setUpdatedAt(new Date());
        lotMapper.update(lot);
        return lotMapper.findById(lot.getId());
    }

    @Override
    public void delete(Long id) {
        lotMapper.delete(id);
    }

    @Override
    public List<Lot> findByMaterialId(Long materialId) {
        return lotMapper.findByMaterialId(materialId);
    }
}
