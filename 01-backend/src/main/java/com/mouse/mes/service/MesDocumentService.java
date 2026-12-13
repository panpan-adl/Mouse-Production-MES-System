package com.mouse.mes.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.entity.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Explicit draft/confirm/post documents; quantities are checked again under the global posting lock. */
@Service
public class MesDocumentService {
    private final JdbcTemplate db;private final MesRulesService rules;private final StockInService in;private final StockOutService out;private final LineStockService line;private final ObjectMapper json;
    private static final Set<String> KINDS=Set.of("PURCHASE_RECEIPT","PURCHASE_RETURN","PRODUCTION_RECEIPT","SALES_SHIPMENT","SALES_RETURN","LINE_RETURN","LINE_ISSUE");
    private static final String COMMON_INCOMING_CODE="QC-AUTO-I-COMMON";
    public MesDocumentService(JdbcTemplate db,MesRulesService rules,StockInService in,StockOutService out,LineStockService line,ObjectMapper json){this.db=db;this.rules=rules;this.in=in;this.out=out;this.line=line;this.json=json;}
    static long id(Object v){return MesRulesService.id(v);}static BigDecimal dec(Object v){return MesRulesService.dec(v);}static void require(boolean b,String m){MesRulesService.require(b,m);}
    private long count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Long.class,args));}
    private void lock(){db.queryForList("SELECT id FROM mm_guard WHERE id=1 FOR UPDATE");}
    public List<Map<String,Object>> documents(){return db.queryForList("SELECT d.*,w.warehouse_name,u.real_name actor_name FROM mm_document d JOIN t_warehouse w ON w.id=d.warehouse_id LEFT JOIN t_user u ON u.id=d.actor_id ORDER BY d.id DESC");}
    public List<Map<String,Object>> lines(long doc){return db.queryForList("SELECT l.*,m.material_code,m.material_name,b.lot_no,(SELECT status FROM mm_document_check c WHERE c.line_id=l.id ORDER BY id DESC LIMIT 1) qc_status FROM mm_document_line l JOIN t_material m ON m.id=l.material_id JOIN t_lot b ON b.id=l.lot_id WHERE document_id=? ORDER BY l.id",doc);}
    public List<Map<String,Object>> pendingInspections(){
        return db.queryForList("""
                SELECT d.id,d.code,d.kind,w.warehouse_name,COUNT(*) AS pending_batches
                FROM mm_document d
                JOIN t_warehouse w ON w.id=d.warehouse_id
                JOIN mm_document_line l ON l.document_id=d.id
                WHERE d.status IN ('DRAFT','CONFIRMED') AND d.kind IN ('PURCHASE_RECEIPT','SALES_SHIPMENT')
                  AND COALESCE((SELECT c.status FROM mm_document_check c WHERE c.line_id=l.id ORDER BY c.id DESC LIMIT 1),'')<>'RELEASED'
                GROUP BY d.id,d.code,d.kind,w.warehouse_name
                ORDER BY d.id DESC
                """);
    }
    @Transactional
    public List<Map<String,Object>> inspectionTemplates(long documentId,long actor){
        lock();var docs=db.queryForList("SELECT * FROM mm_document WHERE id=?",documentId);require(docs.size()==1,"仓储单据不存在");var doc=docs.get(0);
        require(Set.of("DRAFT","CONFIRMED").contains(doc.get("status")),"已过账单据不能生成检验模板");String kind=doc.get("kind").toString();String qcKind=kind.equals("PURCHASE_RECEIPT")?"INCOMING":"SHIPPING";
        require(Set.of("PURCHASE_RECEIPT","SALES_SHIPMENT","SALES_RETURN").contains(kind),"该单据类型无需生成检验模板");
        var materials=db.queryForList("SELECT DISTINCT l.material_id,m.material_name FROM mm_document_line l JOIN t_material m ON m.id=l.material_id WHERE l.document_id=?",documentId);require(!materials.isEmpty(),"单据没有物料明细");
        if(kind.equals("PURCHASE_RECEIPT"))return incomingTemplate(materials,actor);
        Set<Long> products=new LinkedHashSet<>();
        for(var material:materials){
            var found=db.queryForList("SELECT product_id FROM mm_product_material WHERE material_id=?",Long.class,material.get("material_id"));
            require(found.size()==1,"请核对成品「"+material.get("material_name")+"」对应的产品");
            products.add(found.get(0));
        }
        require(products.size()==1,"这张单据包含多个产品的物料，请按产品拆分批次后生成对应检验模板");long product=products.iterator().next();
        var existing=usableTemplates(product,qcKind);
        if(!existing.isEmpty())return existing;
        String code="QC-AUTO-S-"+product;
        return createInspectionTemplate(product,qcKind,code,shippingInspectionItems(product,code),actor);
    }
    private List<Map<String,Object>> incomingTemplate(List<Map<String,Object>> materials,long actor){
        Set<Long> commonProducts=commonIncomingProducts(materials);
        for(long product:commonProducts){
            var existing=usableTemplates(product,"INCOMING");
            if(!existing.isEmpty())return existing;
        }
        long product=commonProducts.stream().findFirst().orElse(0L);
        if(product==0){
            var common=usableTemplates(0,"INCOMING");
            if(!common.isEmpty())return common;
        }
        String code=product==0?COMMON_INCOMING_CODE:"QC-AUTO-I-"+product;
        List<Long> checks=List.of(
                checklistItem("QC-AUTO-I-MATERIAL","物料与批次核对","核对到货物料编号、规格和供应商批次与收货单及采购要求一致，记录实际结果。"),
                checklistItem("QC-AUTO-I-APPEARANCE","外观与包装检查","检查物料和包装的完整性，记录破损、受潮、污染或缺件等实际发现。"));
        return createInspectionTemplate(product,"INCOMING",code,checks,actor);
    }
    private Set<Long> commonIncomingProducts(List<Map<String,Object>> materials){
        Set<Long> commonProducts=new TreeSet<>();
        boolean first=true;
        for(var material:materials){
            var products=db.queryForList("SELECT DISTINCT b.product_id FROM mm_bom_line l JOIN mm_bom b ON b.id=l.bom_id WHERE l.material_id=?",Long.class,material.get("material_id"));
            if(first)commonProducts.addAll(products);
            else commonProducts.retainAll(products);
            first=false;
            if(commonProducts.isEmpty())break;
        }
        return commonProducts;
    }
    private List<Map<String,Object>> usableTemplates(long product,String kind){
        return db.queryForList("""
                SELECT q.* FROM mm_qc_template q
                WHERE q.product_id=? AND q.kind=? AND (q.product_id<>0 OR q.code=?)
                  AND EXISTS (SELECT 1 FROM mm_qc_line l JOIN mm_qc_item i ON i.id=l.item_id WHERE l.template_id=q.id)
                ORDER BY q.id DESC LIMIT 1
                """,product,kind,COMMON_INCOMING_CODE);
    }
    private List<Map<String,Object>> createInspectionTemplate(long product,String qcKind,String code,List<Long> checks,long actor){
        var existingCode=db.queryForList("SELECT * FROM mm_qc_template WHERE code=?",code);
        long template;
        if(existingCode.isEmpty()){
            String name=product==0?"通用来料批次检验":db.queryForObject("SELECT CONCAT(product_name,?) FROM t_product WHERE id=?",String.class,qcKind.equals("SHIPPING")?"出货自动检验":"来料自动检验",product);
            if(name.length()>100)name=name.substring(0,100);
            db.update("INSERT INTO mm_qc_template(code,name,product_id,kind,version,phase) VALUES(?,?,?,?,?,'FINAL')",code,name,product,qcKind,"AUTO-1");
            template=id(db.queryForMap("SELECT id FROM mm_qc_template WHERE code=?",code).get("id"));
        }else{
            var row=existingCode.get(0);
            require(id(row.get("product_id"))==product&&qcKind.equals(row.get("kind")),"自动检验模板编号冲突，请联系管理员");
            template=id(row.get("id"));
        }
        for(long check:new LinkedHashSet<>(checks))db.update("INSERT INTO mm_qc_line(template_id,item_id) VALUES(?,?)",template,check);
        db.update("INSERT INTO mm_audit(actor_id,resource,action,record_id) VALUES(?,'qc-templates','GENERATE_FOR_DOCUMENT',?)",actor,template);
        return db.queryForList("SELECT * FROM mm_qc_template WHERE id=?",template);
    }
    private List<Long> templateItemIds(long template){
        return db.queryForList("SELECT l.item_id FROM mm_qc_line l JOIN mm_qc_item i ON i.id=l.item_id WHERE l.template_id=? ORDER BY l.id",Long.class,template);
    }
    private List<Long> shippingInspectionItems(long product,String code){
        var finalTemplates=db.queryForList("""
                SELECT q.id FROM mm_qc_template q
                WHERE q.product_id=? AND q.kind='PROCESS' AND q.phase IN ('FINAL','LAST')
                  AND (q.operation_id IS NULL OR EXISTS (
                      SELECT 1 FROM mm_task_context c WHERE c.operation_id=q.operation_id AND c.is_terminal=1
                  ))
                  AND EXISTS (SELECT 1 FROM mm_qc_line l JOIN mm_qc_item i ON i.id=l.item_id WHERE l.template_id=q.id)
                ORDER BY q.id DESC LIMIT 1
                """,Long.class,product);
        List<Long> checks=new ArrayList<>();
        if(!finalTemplates.isEmpty()){
            checks.addAll(templateItemIds(finalTemplates.get(0)));
        }else{
            checks.add(checklistItem(code+"-VISUAL","成品外观与标识","核对成品型号和标识，检查外观和配件完整性，记录实际发现。"));
            String specification=db.queryForObject("SELECT specification FROM t_product WHERE id=?",String.class,product);
            if(specification!=null&&!specification.isBlank()){
                checks.add(checklistItem(code+"-SPEC","成品规格与功能","按产品档案逐项核对并记录实际结果："+specification.strip()));
            }
        }
        checks.add(checklistItem(code+"-PACK","出货批次与包装","核对实际发货批次、数量和标签与发货单一致，检查包装完整并记录实际结果。"));
        return checks;
    }
    private long checklistItem(String code,String name,String standard){
        var existing=db.queryForList("SELECT id FROM mm_qc_item WHERE code=?",Long.class,code);
        if(!existing.isEmpty())return existing.get(0);
        db.update("INSERT INTO mm_qc_item(code,name,standard,data_type) VALUES(?,?,?,'TEXT')",code,name,standard);
        return db.queryForObject("SELECT id FROM mm_qc_item WHERE code=?",Long.class,code);
    }
    public List<Map<String,Object>> returnLots(String kind,long source){
        require(Set.of("PURCHASE_RETURN","SALES_RETURN").contains(kind),"只支持采购或销售退货批次");boolean sales=kind.equals("SALES_RETURN");String items=sales?"t_stock_out_item":"t_stock_in_item",headers=sales?"t_stock_out":"t_stock_in",fk=sales?"stock_out_id":"stock_in_id",type=sales?"stock_out_type":"stock_in_type";
        return db.queryForList("SELECT i.material_id,i.lot_id,l.lot_no,m.material_name,SUM(i.quantity) received_quantity,SUM(i.quantity)-COALESCE((SELECT SUM(dl.quantity) FROM mm_document_line dl JOIN mm_document d ON d.id=dl.document_id WHERE d.kind=? AND d.source_id=? AND d.status='POSTED' AND dl.material_id=i.material_id AND dl.lot_id=i.lot_id),0) quantity FROM "+items+" i JOIN "+headers+" h ON h.id=i."+fk+" JOIN t_lot l ON l.id=i.lot_id JOIN t_material m ON m.id=i.material_id WHERE h.status='COMPLETED' AND h.source_order_id=? AND h."+type+"=? GROUP BY i.material_id,i.lot_id,l.lot_no,m.material_name HAVING quantity>0",kind,source,source,sales?"SALES_SHIPMENT":"PURCHASE_RECEIPT");
    }
    @Transactional
    public long create(Map<String,Object> v,long actor){
        lock();String kind=String.valueOf(v.get("kind"));require(KINDS.contains(kind),"单据类型无效");long source=id(v.get("source_id")),warehouse=id(v.get("warehouse_id"));require(source>0,"必须选择真实业务来源");require(count("SELECT COUNT(*) FROM t_warehouse WHERE id=? AND status=1",warehouse)==1,"仓库不存在或未启用");
        require(count("SELECT COUNT(*) FROM t_warehouse WHERE id=? AND warehouse_code='WH-A100-LINE'",warehouse)==0,"请选择原仓库或目的仓库；统一线边库由工单台账自动处理");
        String reason=v.get("reason")==null?"":v.get("reason").toString();require(reason.length()<=500,"原因最多500字");if(kind.endsWith("RETURN"))require(!reason.isBlank(),"退货/退料必须填写原因");
        String rule=switch(kind){case "PURCHASE_RECEIPT"->"ITEMRECPT_CODE";case "PURCHASE_RETURN"->"WM_RTVENDOR_CODE";case "PRODUCTION_RECEIPT"->"PRODUCTRECPT_CODE";case "SALES_SHIPMENT"->"PRODUCTSALSE_CODE";case "SALES_RETURN"->"RTSALSE_CODE";case "LINE_ISSUE"->"ISSUE_CODE";default->"RTISSUE_CODE";};
        String code=rules.nextCode(rule);db.update("INSERT INTO mm_document(code,kind,source_id,warehouse_id,reason,actor_id) VALUES(?,?,?,?,?,?)",code,kind,source,warehouse,reason,actor);long doc=id(db.queryForMap("SELECT id FROM mm_document WHERE code=?",code).get("id"));
        String name=Objects.toString(v.get("name"),kind+" "+code);require(!name.isBlank()&&name.length()<=100,"单据名称须为1至100字");java.time.LocalDate date=v.get("business_date")==null?java.time.LocalDate.now():java.time.LocalDate.parse(v.get("business_date").toString());require(!date.isAfter(java.time.LocalDate.now()),"业务日期不能晚于今天");db.update("UPDATE mm_document SET name=?,business_date=? WHERE id=?",name,date,doc);

        Object raw=v.get("lines");require(raw instanceof List&&!((List<?>)raw).isEmpty()&&((List<?>)raw).size()<=200,"请添加1至200行物料");
        for(Object item:(List<?>)raw){require(item instanceof Map,"明细格式无效");Map<?,?> r=(Map<?,?>)item;long material=id(r.get("material_id"));BigDecimal entered=dec(r.get("quantity"));require(entered.signum()>0&&entered.stripTrailingZeros().scale()<=6,"录入数量须为正数且最多六位小数");long unit=id(r.get("unit_id"));BigDecimal q=rules.convert(material,unit,entered);require(q.signum()>0&&q.stripTrailingZeros().scale()<=2,"库存数量须为正数且最多两位小数");long lot=id(r.get("lot_id"));
            if(lot==0){require(kind.equals("PURCHASE_RECEIPT"),"请选择真实库存批次");String lotNo=String.valueOf(r.get("lot_no"));require(!lotNo.isBlank()&&!lotNo.equals("null")&&lotNo.length()<=64,"采购入库必须填写批次号，最多64字");var found=db.queryForList("SELECT id FROM t_lot WHERE lot_no=? AND material_id=?",lotNo,material);if(found.isEmpty())db.update("INSERT INTO t_lot(material_id,lot_no,production_date) VALUES(?,?,CURDATE())",material,lotNo);lot=id(db.queryForMap("SELECT id FROM t_lot WHERE lot_no=? AND material_id=?",lotNo,material).get("id"));}
            require(count("SELECT COUNT(*) FROM t_lot WHERE id=? AND material_id=?",lot,material)==1,"物料与批次不匹配");Long location=id(r.get("location_id"))==0?null:id(r.get("location_id"));if(location!=null)require(count("SELECT COUNT(*) FROM t_location WHERE id=? AND warehouse_id=? AND is_deleted=0 AND status='1'",location,warehouse)==1,"库位不属于该仓库");
            require(count("SELECT COUNT(*) FROM mm_document_line WHERE document_id=? AND material_id=? AND lot_id=? AND COALESCE(location_id,0)=?",doc,material,lot,location==null?0:location)==0,"同一物料批次库位请合并数量");
            db.update("INSERT INTO mm_document_line(document_id,material_id,lot_id,location_id,quantity,source_line_id,input_unit_id,entered_quantity) VALUES(?,?,?,?,?,?,?,?)",doc,material,lot,location,q,id(r.get("source_line_id"))==0?null:id(r.get("source_line_id")),unit==0?null:unit,entered);
        }
        validateSource(db.queryForMap("SELECT * FROM mm_document WHERE id=?",doc));return doc;
    }
    @Transactional
    public void edit(long doc,Map<String,Object> body,long actor){
        lock();var existing=db.queryForMap("SELECT * FROM mm_document WHERE id=? FOR UPDATE",doc);require("DRAFT".equals(existing.get("status")),"只有草稿可以编辑，已确认或过账单据须保留原始凭据");
        var input=new LinkedHashMap<>(body);input.put("kind",existing.get("kind"));
        // Reuse every draft validation in this transaction, retaining the original public document number.
        long staged=create(input,actor);var replacement=db.queryForMap("SELECT * FROM mm_document WHERE id=?",staged);
        db.update("DELETE FROM mm_document_line WHERE document_id=?",doc);
        db.update("UPDATE mm_document_line SET document_id=? WHERE document_id=?",doc,staged);
        db.update("UPDATE mm_document SET name=?,business_date=?,source_id=?,warehouse_id=?,reason=? WHERE id=?",replacement.get("name"),replacement.get("business_date"),replacement.get("source_id"),replacement.get("warehouse_id"),replacement.get("reason"),doc);
        db.update("DELETE FROM mm_document WHERE id=?",staged);
        db.update("INSERT INTO mm_audit(actor_id,resource,action,record_id) VALUES(?,'mes:document','EDIT',?)",actor,doc);
    }
    private BigDecimal sumPosted(String kind,long source,long material,Long lot){return db.queryForObject("SELECT COALESCE(SUM(l.quantity),0) FROM mm_document_line l JOIN mm_document d ON d.id=l.document_id WHERE d.kind=? AND d.source_id=? AND d.status='POSTED' AND l.material_id=?"+(lot==null?"":" AND l.lot_id=?"),BigDecimal.class,lot==null?new Object[]{kind,source,material}:new Object[]{kind,source,material,lot});}
    private void validateSource(Map<String,Object> doc){
        require(count("SELECT COUNT(*) FROM t_warehouse WHERE id=? AND status=1",doc.get("warehouse_id"))==1,"仓库已停用，不能执行新业务");
        require(count("SELECT COUNT(*) FROM mm_document_line l LEFT JOIN t_location p ON p.id=l.location_id WHERE l.document_id=? AND l.location_id IS NOT NULL AND (p.id IS NULL OR p.is_deleted<>0 OR p.status<>'1' OR p.warehouse_id<>?)",doc.get("id"),doc.get("warehouse_id"))==0,"库位已停用、删除或不属于该仓库，请调整草稿");
        String kind=doc.get("kind").toString();long source=id(doc.get("source_id")),docId=id(doc.get("id"));
        var grouped=db.queryForList("SELECT material_id,lot_id,SUM(quantity) quantity FROM mm_document_line WHERE document_id=? GROUP BY material_id,lot_id",docId);
        require(!grouped.isEmpty(),"单据没有明细");
        if(kind.startsWith("PURCHASE"))require(count("SELECT COUNT(*) FROM t_purchase_order WHERE id=? AND is_deleted=0 AND status IN ('APPROVED','PARTIAL_RECEIVED','COMPLETED')",source)==1,"采购来源必须为已审批采购订单");
        if(kind.equals("SALES_SHIPMENT"))require(count("SELECT COUNT(*) FROM t_order WHERE id=? AND deleted=0 AND order_status=2",source)==1,"销售来源必须为生产中订单");
        for(var r:grouped){long material=id(r.get("material_id")),lot=id(r.get("lot_id"));BigDecimal q=dec(r.get("quantity"));
            if(kind.equals("PURCHASE_RECEIPT")){
                BigDecimal ordered=db.queryForObject("SELECT COALESCE(SUM(quantity-received_quantity),0) FROM t_purchase_order_item WHERE po_id=? AND material_id=?",BigDecimal.class,source,material);
                BigDecimal allLines=db.queryForObject("SELECT SUM(quantity) FROM mm_document_line WHERE document_id=? AND material_id=?",BigDecimal.class,docId,material);require(allLines.compareTo(ordered)<=0,"到货数量超过采购剩余量或物料不属于该采购单");
            }else if(kind.equals("PURCHASE_RETURN")){
                BigDecimal original=db.queryForObject("SELECT COALESCE(SUM(i.quantity),0) FROM t_stock_in_item i JOIN t_stock_in s ON s.id=i.stock_in_id WHERE s.source_order_id=? AND s.stock_in_type='PURCHASE_RECEIPT' AND s.status='COMPLETED' AND i.material_id=? AND i.lot_id=?",BigDecimal.class,source,material,lot);
                require(sumPosted(kind,source,material,lot).add(q).compareTo(original)<=0,"退货批次未从该供应商采购入库，或累计退货超过收货数量");
            }else if(kind.equals("SALES_RETURN")){
                BigDecimal shipped=db.queryForObject("SELECT COALESCE(SUM(i.quantity),0) FROM t_stock_out_item i JOIN t_stock_out s ON s.id=i.stock_out_id WHERE s.source_order_id=? AND s.stock_out_type='SALES_SHIPMENT' AND i.material_id=? AND i.lot_id=?",BigDecimal.class,source,material,lot);
                require(sumPosted(kind,source,material,lot).add(q).compareTo(shipped)<=0,"退货批次不属于原订单，或累计退货超过发货数量");
            }else if(kind.equals("SALES_SHIPMENT")){
                var order=db.queryForMap("SELECT * FROM t_order WHERE id=?",source);
                require(count("SELECT COUNT(*) FROM mm_work_product wp JOIN mm_work_order w ON w.id=wp.work_order_id JOIN t_production_plan p ON p.id=w.plan_id JOIN t_lot l ON l.material_id=wp.material_id AND l.lot_no=CONCAT('FG-MO-',w.id) WHERE p.order_id=? AND wp.material_id=? AND l.id=? AND w.status='PRODUCTION_COMPLETED'",source,material,lot)>0,"发货批次必须来自此订单已放行完工的制造工单");
                BigDecimal legacy=db.queryForObject("SELECT COALESCE(SUM(quantity),0) FROM mm_stock_posting WHERE kind='SHIP' AND source_id=?",BigDecimal.class,source);
                BigDecimal allPosted=db.queryForObject("SELECT COALESCE(SUM(l.quantity),0) FROM mm_document_line l JOIN mm_document d ON d.id=l.document_id WHERE d.kind='SALES_SHIPMENT' AND d.source_id=? AND d.status='POSTED'",BigDecimal.class,source);
                BigDecimal total=db.queryForObject("SELECT SUM(quantity) FROM mm_document_line WHERE document_id=?",BigDecimal.class,docId);require(total.add(allPosted).add(legacy).compareTo(dec(order.get("quantity")))<=0,"累计发货超过订单数量");
            }else if(kind.equals("PRODUCTION_RECEIPT")){
                require(count("SELECT COUNT(*) FROM mm_work_order w JOIN mm_work_product p ON p.work_order_id=w.id WHERE w.id=? AND w.status='PRODUCTION_COMPLETED' AND p.material_id=?",source,material)==1,"仅可入库已全部检验放行工单的产成品");require(lot==line.outputLot(source,material),"生产入库批次与工单不匹配");
            }else if(kind.equals("LINE_ISSUE")){
                require(count("SELECT COUNT(*) FROM mm_work_order WHERE id=? AND status IN('CREATED','IN_PROGRESS')",source)==1,"已冻结或已完成工单不能继续领料");
                BigDecimal required=db.queryForObject("SELECT COALESCE(SUM(required_quantity),0) FROM mm_work_material WHERE work_order_id=? AND material_id=?",BigDecimal.class,source,material);
                BigDecimal issued=db.queryForObject("SELECT COALESCE(SUM(quantity),0) FROM mm_line_movement WHERE work_order_id=? AND material_id=? AND kind IN ('ISSUE','LINE_ISSUE','LINE_RETURN')",BigDecimal.class,source,material);
                BigDecimal total=db.queryForObject("SELECT SUM(quantity) FROM mm_document_line WHERE document_id=? AND material_id=?",BigDecimal.class,docId,material);require(issued.add(total).compareTo(required)<=0,"累计净领料超过工单BOM需求");
            }else if(kind.equals("LINE_RETURN"))require(count("SELECT COUNT(*) FROM mm_work_material WHERE work_order_id=? AND material_id=?",source,material)==1,"生产退料只可退回该工单原材料");
        }
    }
    @Transactional
    public void confirm(long doc){confirm(doc,0);}
    @Transactional
    public void confirm(long doc,long actor){
        lock();
        var row=db.queryForMap("SELECT * FROM mm_document WHERE id=? FOR UPDATE",doc);
        require("DRAFT".equals(row.get("status")),"仅草稿可确认");
        validateSource(row);
        if("PURCHASE_RECEIPT".equals(row.get("kind")))inspectionTemplates(doc,actor>0?actor:id(row.get("actor_id")));
        db.update("UPDATE mm_document SET status='CONFIRMED' WHERE id=?",doc);
    }
    @Transactional
    public void cancel(long doc){lock();require(db.update("UPDATE mm_document SET status='CANCELLED' WHERE id=? AND status IN ('DRAFT','CONFIRMED')",doc)==1,"已过账单据不能取消，应开反向单据");}
    @Transactional(rollbackFor=Exception.class)
    public void inspectLine(long lineId,Map<String,Object> v,long actor)throws Exception{
        lock();var row=db.queryForMap("SELECT l.*,d.kind,d.status document_status FROM mm_document_line l JOIN mm_document d ON d.id=l.document_id WHERE l.id=? FOR UPDATE",lineId);require(Set.of("DRAFT","CONFIRMED").contains(row.get("document_status")),"已过账或取消单据不能修改检验");
        long template=id(v.get("template_id"));var t=db.queryForMap("SELECT * FROM mm_qc_template WHERE id=?",template);String expected=row.get("kind").equals("PURCHASE_RECEIPT")?"INCOMING":"SHIPPING";require(expected.equals(t.get("kind")),"检测模板场景不匹配");
        if(expected.equals("INCOMING")){
            boolean common=id(t.get("product_id"))==0&&COMMON_INCOMING_CODE.equals(t.get("code"));
            boolean applies=common
                    ?commonIncomingProducts(db.queryForList("SELECT DISTINCT material_id FROM mm_document_line WHERE document_id=?",row.get("document_id"))).isEmpty()
                    :count("SELECT COUNT(*) FROM mm_bom_line l JOIN mm_bom b ON b.id=l.bom_id WHERE b.product_id=? AND l.material_id=?",t.get("product_id"),row.get("material_id"))>0;
            require(applies,"检测模板不适用于此物料");
        }
        else require(count("SELECT COUNT(*) FROM mm_product_material WHERE product_id=? AND material_id=?",t.get("product_id"),row.get("material_id"))>0,"出货检测模板产品不匹配");
        BigDecimal qualified=dec(v.get("qualified_quantity"));require(qualified.signum()>=0&&qualified.compareTo(dec(row.get("quantity")))<=0,"合格数量无效");boolean passed=qualified.compareTo(dec(row.get("quantity")))==0;
        require(v.get("results") instanceof Map,"请填写检测项结果");Map<?,?> results=(Map<?,?>)v.get("results");var items=db.queryForList("SELECT i.* FROM mm_qc_item i JOIN mm_qc_line l ON l.item_id=i.id WHERE l.template_id=?",template);require(!items.isEmpty(),"模板没有检测项");List<Object> snapshot=new ArrayList<>();
        for(var item:items){Object raw=results.get(String.valueOf(item.get("id")));require(raw instanceof Map,"检测项未填写完整");Map<?,?> r=(Map<?,?>)raw;String actual=String.valueOf(r.getOrDefault("actual",null));require(!actual.isBlank()&&!actual.equals("null"),"检测值不能为空");String verdict=String.valueOf(r.get("result"));require(Set.of("PASS","FAIL").contains(verdict),"检测结论无效");if("NUMBER".equals(item.get("data_type"))){BigDecimal a=dec(actual);verdict=a.compareTo(dec(item.get("lower_limit")))>=0&&a.compareTo(dec(item.get("upper_limit")))<=0?"PASS":"FAIL";}passed&=verdict.equals("PASS");snapshot.add(Map.of("item",item,"actual",actual,"result",verdict));}
        db.update("INSERT INTO mm_document_check(line_id,template_id,quantity,qualified_quantity,results,status,actor_id) VALUES(?,?,?,?,?,?,?)",lineId,template,row.get("quantity"),qualified,json.writeValueAsString(snapshot),passed?"RELEASED":"BLOCKED",actor);
    }
    @Transactional(rollbackFor=Exception.class)
    public int inspectDocument(long documentId,Map<String,Object> input,long actor)throws Exception{
        lock();var documents=db.queryForList("SELECT * FROM mm_document WHERE id=? FOR UPDATE",documentId);
        require(documents.size()==1,"入库／出库单不存在");var document=documents.get(0);
        require(Set.of("DRAFT","CONFIRMED").contains(document.get("status")),"已过账或取消单据不能修改检验");
        require(Set.of("PURCHASE_RECEIPT","SALES_SHIPMENT","SALES_RETURN").contains(document.get("kind")),"该单据类型不支持整单批量检验");
        require(input.get("lines") instanceof List,"请选择需要检验的物料批次");var lines=(List<?>)input.get("lines");
        require(!lines.isEmpty()&&lines.size()<=200,"请选择1至200个物料批次");
        require(id(input.get("template_id"))>0,"请选择检测模板");
        require(input.get("results") instanceof Map,"请填写检测项结果");
        Set<Long> selected=new HashSet<>();
        for(Object raw:lines){
            require(raw instanceof Map,"检验明细格式无效");var row=(Map<?,?>)raw;long lineId=id(row.get("line_id"));
            require(lineId>0&&selected.add(lineId),"物料批次不能重复或为空");
            require(count("SELECT COUNT(*) FROM mm_document_line WHERE id=? AND document_id=?",lineId,documentId)==1,"所选物料批次不属于当前单据，请刷新后重试");
            require(row.get("qualified_quantity")!=null&&dec(row.get("qualified_quantity")).stripTrailingZeros().scale()<=2,"请填写每个批次的合格数量，最多两位小数");
        }
        for(Object raw:lines){var row=(Map<?,?>)raw;var values=new LinkedHashMap<String,Object>();values.put("template_id",input.get("template_id"));values.put("results",input.get("results"));values.put("qualified_quantity",row.get("qualified_quantity"));inspectLine(id(row.get("line_id")),values,actor);}
        return lines.size();
    }
    @Transactional
    public void post(long doc,long actor){
        lock();var d=db.queryForMap("SELECT * FROM mm_document WHERE id=? FOR UPDATE",doc);if("POSTED".equals(d.get("status")))return;require("CONFIRMED".equals(d.get("status")),"请先确认单据再执行过账");validateSource(d);String kind=d.get("kind").toString();long source=id(d.get("source_id")),warehouse=id(d.get("warehouse_id"));var rows=lines(doc);
        boolean incoming=Set.of("PURCHASE_RECEIPT","PRODUCTION_RECEIPT","SALES_RETURN","LINE_RETURN").contains(kind);
        if(Set.of("PURCHASE_RECEIPT","SALES_SHIPMENT","SALES_RETURN").contains(kind))for(var r:rows)require("RELEASED".equals(r.get("qc_status")),"必须逐物料批次检验放行后才能过账");
        List<StockInItem> ins=new ArrayList<>();List<StockOutItem> outs=new ArrayList<>();
        for(var r:rows){long material=id(r.get("material_id")),lot=id(r.get("lot_id"));BigDecimal q=dec(r.get("quantity"));Long location=r.get("location_id")==null?null:id(r.get("location_id"));
            if(incoming){require(location!=null,"入库必须选择有效库位");StockInItem item=new StockInItem();item.setMaterialId(material);item.setLotId(lot);item.setLocationId(location);item.setQuantity(q);ins.add(item);}
            else if(location!=null){StockOutItem item=new StockOutItem();item.setMaterialId(material);item.setLotId(lot);item.setLocationId(location);item.setQuantity(q);outs.add(item);}
            else {BigDecimal left=q;for(var stock:db.queryForList("SELECT * FROM t_inventory WHERE warehouse_id=? AND material_id=? AND lot_id=? AND is_deleted=0 AND quantity>0 ORDER BY id FOR UPDATE",warehouse,material,lot)){if(left.signum()==0)break;BigDecimal take=dec(stock.get("quantity")).min(left);StockOutItem item=new StockOutItem();item.setMaterialId(material);item.setLotId(lot);item.setLocationId(stock.get("location_id")==null?null:id(stock.get("location_id")));item.setQuantity(take);outs.add(item);left=left.subtract(take);}require(left.signum()==0,"所选仓库批次库存不足");}
        }
        if(Set.of("LINE_RETURN","PRODUCTION_RECEIPT","LINE_ISSUE").contains(kind))for(var r:db.queryForList("SELECT material_id,lot_id,SUM(quantity) quantity FROM mm_document_line WHERE document_id=? GROUP BY material_id,lot_id",doc))line.move(source,id(r.get("material_id")),id(r.get("lot_id")),kind.equals("LINE_ISSUE")?dec(r.get("quantity")):dec(r.get("quantity")).negate(),kind,doc,actor);
        if(incoming){StockIn s=new StockIn();s.setStockInNo(d.get("code").toString());s.setStockInType(kind);s.setSourceOrderId(source);s.setSourceOrderNo(d.get("code").toString());s.setWarehouseId(warehouse);s.setCreatedBy(actor);s.setItems(ins);PostingScope.execute(()->in.create(s));}
        else {StockOut s=new StockOut();s.setStockOutNo(d.get("code").toString());s.setStockOutType(kind);s.setSourceOrderId(source);s.setSourceOrderNo(d.get("code").toString());s.setWarehouseId(warehouse);s.setCreatedBy(actor);s.setItems(outs);PostingScope.execute(()->out.create(s));}
        db.update("UPDATE mm_document SET status='POSTED',posted_at=NOW() WHERE id=?",doc);
        if(kind.equals("PURCHASE_RECEIPT")){
            for(var r:db.queryForList("SELECT material_id,SUM(quantity) quantity FROM mm_document_line WHERE document_id=? GROUP BY material_id",doc)){BigDecimal left=dec(r.get("quantity"));for(var item:db.queryForList("SELECT * FROM t_purchase_order_item WHERE po_id=? AND material_id=? AND received_quantity<quantity ORDER BY id FOR UPDATE",source,r.get("material_id"))){BigDecimal take=dec(item.get("quantity")).subtract(dec(item.get("received_quantity"))).min(left);db.update("UPDATE t_purchase_order_item SET received_quantity=received_quantity+? WHERE id=?",take,item.get("id"));left=left.subtract(take);if(left.signum()==0)break;}}
            db.update("UPDATE t_purchase_order SET status=IF(EXISTS(SELECT 1 FROM t_purchase_order_item WHERE po_id=? AND received_quantity<quantity),'PARTIAL_RECEIVED','COMPLETED') WHERE id=?",source,source);
        }
        if(kind.equals("SALES_SHIPMENT")){
            BigDecimal total=db.queryForObject("SELECT COALESCE(SUM(l.quantity),0) FROM mm_document_line l JOIN mm_document d ON d.id=l.document_id WHERE d.kind='SALES_SHIPMENT' AND d.source_id=? AND d.status='POSTED'",BigDecimal.class,source);
            if(total.compareTo(dec(db.queryForMap("SELECT quantity FROM t_order WHERE id=?",source).get("quantity")))==0)db.update("UPDATE t_order SET order_status=3 WHERE id=?",source);
        }
        db.update("INSERT INTO mm_audit(actor_id,resource,action,record_id) VALUES(?,'stock-documents',?,?)",actor,kind,doc);
    }
}
