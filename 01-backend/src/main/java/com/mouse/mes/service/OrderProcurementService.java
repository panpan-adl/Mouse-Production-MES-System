package com.mouse.mes.service;

import com.mouse.mes.dto.PurchaseOrderRequest;
import com.mouse.mes.entity.PurchaseOrder;
import com.mouse.mes.entity.PurchaseOrderItem;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One purchase draft covers the current uncovered material demand of one sales order. */
@Service
public class OrderProcurementService {
    public record CreateRequest(Long supplierId, String expectedDate, Long bomId, List<PurchaseOrderItem> items) {}
    private final JdbcTemplate db;
    private final FoundationService foundation;
    private final PurchaseOrderService purchases;
    public OrderProcurementService(JdbcTemplate db, FoundationService foundation, PurchaseOrderService purchases) {
        this.db=db; this.foundation=foundation; this.purchases=purchases;
    }
    private static long id(Object value) { return MesRulesService.id(value); }
    private static BigDecimal dec(Object value) { return MesRulesService.dec(value); }
    private static void require(boolean ok,String message) { MesRulesService.require(ok,message); }
    private void lock() { db.queryForList("SELECT id FROM mm_guard WHERE id=1 FOR UPDATE"); }

    public Map<String,Object> options() {
        return Map.of("orders",db.queryForList("""
                SELECT o.id,o.order_no,o.product_name,o.quantity,
                       GREATEST(o.quantity-COALESCE((
                           SELECT SUM(w.quantity)
                           FROM mm_work_order w JOIN t_production_plan p ON p.id=w.plan_id
                           WHERE p.order_id=o.id AND p.product_name=o.product_name
                             AND w.status NOT IN ('TERMINATED','CANCELLED')
                       ),0),0) AS uncovered_quantity
                FROM t_order o
                WHERE o.deleted=0 AND o.order_status IN (1,2)
                ORDER BY o.id DESC
                """),
                "boms",foundation.bomVersions());
    }

    public Map<String,Object> ensureBom(long orderId,long actor){
        var products=db.queryForList("""
                SELECT p.id FROM t_order o JOIN t_product p ON p.product_name=o.product_name
                WHERE o.id=? AND o.deleted=0 AND o.order_status IN (1,2)
                """,Long.class,orderId);
        require(products.size()==1,"请核对该销售订单对应的产品档案");
        return foundation.ensureBomVersion(products.get(0),actor);
    }

    @Transactional
    public Map<String,Object> preview(long orderId,Long bomId) {
        lock();
        var orders=db.queryForList("SELECT * FROM t_order WHERE id=? AND deleted=0 AND order_status IN (1,2)",orderId);
        require(orders.size()==1,"请选择已确认或生产中的销售订单");
        var order=orders.get(0);
        var works=db.queryForList("SELECT w.*,p.product_name FROM mm_work_order w JOIN t_production_plan p ON p.id=w.plan_id WHERE p.order_id=? AND w.status NOT IN ('TERMINATED','CANCELLED') ORDER BY w.id",orderId);
        Map<Long,BigDecimal> demand=new TreeMap<>();
        BigDecimal covered=BigDecimal.ZERO;
        for(var work:works) {
            if(Objects.equals(work.get("product_name"),order.get("product_name"))) covered=covered.add(dec(work.get("quantity")));
            var materials=db.queryForList("SELECT m.*,COALESCE((SELECT SUM(x.quantity) FROM mm_line_movement x WHERE x.work_order_id=m.work_order_id AND x.material_id=m.material_id AND x.kind IN ('ISSUE','LINE_ISSUE','LINE_RETURN')),0) issued_quantity FROM mm_work_material m WHERE m.work_order_id=?",work.get("id"));
            require(!materials.isEmpty(),"制造工单缺少物料快照，请先核对BOM，不可自动猜测采购需求");
            for(var material:materials) demand.merge(id(material.get("material_id")),dec(material.get("required_quantity")).subtract(dec(material.get("issued_quantity"))).max(BigDecimal.ZERO),BigDecimal::add);
        }
        BigDecimal uncovered=dec(order.get("quantity")).subtract(covered);
        require(uncovered.signum()>=0,"工单数量已超过销售订单数量，请先核对生产计划");
        if(uncovered.signum()>0) {
            String productName=String.valueOf(order.get("product_name"));
            List<Long> boms=db.queryForList("SELECT b.id FROM mm_bom b JOIN t_product p ON p.id=b.product_id WHERE p.product_name=? ORDER BY b.id DESC",Long.class,productName);
            require(!boms.isEmpty(),"请先在「产品与工艺」为 "+productName+" 建立物料清单（BOM），再计算未下发部分的采购缺口");
            require(bomId!=null||boms.size()==1,"请选择 "+productName+" 本次使用的 BOM 版本");
            require(bomId==null||boms.contains(bomId),"选中的 BOM 版本不属于 "+productName+"，请重新选择");
            long selectedBom=bomId==null?boms.get(0):bomId;
            for(var material:foundation.expand(selectedBom,uncovered)) demand.merge(id(material.get("id")),dec(material.get("required_quantity")),BigDecimal::add);
        }
        List<Map<String,Object>> lines=new ArrayList<>();
        for(var entry:demand.entrySet()) {
            long material=entry.getKey();
            var row=new LinkedHashMap<>(db.queryForMap("SELECT id AS material_id,material_code,material_name,unit,status FROM t_material WHERE id=?",material));
            require(id(row.get("status"))==1,"物料已停用，请先核对："+row.get("material_code"));
            BigDecimal needed=entry.getValue();
            require(needed.stripTrailingZeros().scale()<=2,"物料需求精度超过库存两位小数，请核对BOM");
            BigDecimal available=db.queryForObject("SELECT COALESCE(SUM(i.quantity),0) FROM t_inventory i JOIN t_warehouse w ON w.id=i.warehouse_id JOIN t_lot l ON l.id=i.lot_id AND l.material_id=i.material_id LEFT JOIN t_location p ON p.id=i.location_id WHERE i.material_id=? AND i.is_deleted=0 AND i.quantity>0 AND w.status=1 AND w.warehouse_code<>'WH-A100-LINE' AND l.is_deleted=0 AND (l.expire_date IS NULL OR l.expire_date>NOW()) AND (i.location_id IS NULL OR (p.warehouse_id=i.warehouse_id AND p.is_deleted=0 AND p.status='1'))",BigDecimal.class,material);
            BigDecimal pending=db.queryForObject("SELECT COALESCE(SUM(GREATEST(i.quantity-i.received_quantity,0)),0) FROM t_purchase_order_item i JOIN t_purchase_order p ON p.id=i.po_id WHERE i.material_id=? AND p.is_deleted=0 AND p.status IN ('DRAFT','SUBMITTED','APPROVED','PARTIAL_RECEIVED') AND (EXISTS(SELECT 1 FROM mm_order_procurement a WHERE a.po_id=p.id AND a.order_id=?) OR EXISTS(SELECT 1 FROM mm_purchase_request_order a JOIN t_material_request r ON r.id=a.request_id JOIN t_production_task t ON t.id=r.source_task_id JOIN t_production_plan plan ON plan.id=t.plan_id WHERE a.po_id=p.id AND plan.order_id=?))",BigDecimal.class,material,orderId,orderId);
            row.put("required_quantity",needed); row.put("available_quantity",available); row.put("pending_quantity",pending);
            row.put("shortage_quantity",needed.subtract(available).subtract(pending).max(BigDecimal.ZERO));
            row.remove("status"); lines.add(row);
        }
        return Map.of("order",order,"lines",lines);
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public PurchaseOrder create(long orderId,CreateRequest input,long actor) {
        lock();
        var preview=preview(orderId,input.bomId());
        var order=(Map<String,Object>)preview.get("order");
        var shortages=((List<Map<String,Object>>)preview.get("lines")).stream().filter(l->dec(l.get("shortage_quantity")).signum()>0).toList();
        require(!shortages.isEmpty(),"现有库存及已生成的采购单已覆盖缺口，无需重复采购");
        require(input.items()!=null&&input.items().size()==shortages.size(),"库存或在途采购已变化，请重新计算缺口后再生成采购单");
        Map<Long,PurchaseOrderItem> submitted=new HashMap<>();
        for(var item:input.items()) require(item!=null&&item.getMaterialId()!=null&&submitted.put(item.getMaterialId(),item)==null,"采购明细不能重复或为空");
        List<PurchaseOrderItem> items=new ArrayList<>();
        for(var line:shortages) {
            var entered=submitted.get(id(line.get("material_id")));
            require(entered!=null&&entered.getQuantity()!=null&&entered.getQuantity().compareTo(dec(line.get("shortage_quantity")))==0,"库存或在途采购已变化，请重新计算缺口后再生成采购单");
            require(entered.getUnitPrice()!=null&&entered.getUnitPrice().signum()>=0&&entered.getUnitPrice().stripTrailingZeros().scale()<=2,"请填写非负单价，最多两位小数");
            var item=new PurchaseOrderItem(); item.setMaterialId(entered.getMaterialId()); item.setQuantity(dec(line.get("shortage_quantity"))); item.setUnitPrice(entered.getUnitPrice()); item.setAmount(item.getQuantity().multiply(item.getUnitPrice())); items.add(item);
        }
        var request=new PurchaseOrderRequest();
        request.setPoNo("PO-SO-"+orderId+"-"+UUID.randomUUID().toString().substring(0,8).toUpperCase(Locale.ROOT));
        request.setSupplierId(input.supplierId()); request.setOrderDate(new Date());
        if(input.expectedDate()!=null&&!input.expectedDate().isBlank())request.setExpectedDate(java.sql.Date.valueOf(input.expectedDate()));
        request.setStatus("DRAFT"); request.setCreatedBy(actor); request.setItems(items);
        request.setRemark("按销售订单 "+order.get("order_no")+" 汇总缺口生成；已扣除有效库存、已领物料及本订单在途采购");
        var created=purchases.create(request);
        db.update("INSERT INTO mm_order_procurement(po_id,order_id,actor_id) VALUES(?,?,?)",created.getId(),orderId,actor);
        db.update("INSERT INTO mm_audit(actor_id,resource,action,record_id) VALUES(?,'purchase-order','CREATE_FROM_ORDER',?)",actor,created.getId());
        return created;
    }
}
