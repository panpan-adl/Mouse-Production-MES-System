package com.mouse.mes.impl;

import com.mouse.mes.entity.Product;
import com.mouse.mes.mapper.ProductMapper;
import com.mouse.mes.service.ProductService;
import com.mouse.mes.service.ProductCache;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

@Service
public class ProductServiceImpl implements ProductService {

    @Autowired
    private ProductMapper productMapper;

    @Autowired(required = false)
    private ProductCache productCache;

    @Override
    public List<Product> findAll() {
        return productMapper.findAll();
    }

    @Override
    public Product findById(Long id) {
        return productCache == null ? productMapper.findById(id)
                : productCache.findById(id, () -> productMapper.findById(id));
    }

    @Override
    public Product findByProductCode(String productCode) {
        return productMapper.findByProductCode(productCode);
    }

    @Override
    @Transactional
    public Product create(Product product) {
        product.setCreateTime(new Date());
        product.setUpdateTime(new Date());
        if (product.getStatus() == null) {
            product.setStatus(1);
        }
        productMapper.insert(product);
        if (productCache != null) productCache.afterWrite(product.getId());
        return product;
    }

    @Override
    @Transactional
    public Product update(Product product) {
        if (productCache != null) productCache.beforeWrite(product.getId());
        product.setUpdateTime(new Date());
        productMapper.update(product);
        if (productCache != null) productCache.afterWrite(product.getId());
        return productMapper.findById(product.getId());
    }

    @Override
    @Transactional
    public void delete(Long id) {
        if (productCache != null) productCache.beforeWrite(id);
        productMapper.delete(id);
        if (productCache != null) productCache.afterWrite(id);
    }
}
