package com.mouse.mes.service;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Prepares operation checklists from saved templates or product specifications. */
@Service
public class WorkOrderInspectionService {
    private final JdbcTemplate db;
    private final FoundationService foundation;
    public WorkOrderInspectionService(JdbcTemplate db,FoundationService foundation){this.db=db;this.foundation=foundation;}
    private static long id(Object v){return MesRulesService.id(v);}
    private static void require(boolean ok,String message){MesRulesService.require(ok,message);}
    private Map<String,Object> work(long workOrder){
        db.queryForList("SELECT id FROM mm_guard WHERE id=1 FOR UPDATE");
        var rows=db.queryForList("SELECT w.*,p.product_name FROM mm_work_order w JOIN t_production_plan p ON p.id=w.plan_id WHERE w.id=? FOR UPDATE",workOrder);
        require(rows.size()==1,"生产工单不存在");var work=rows.get(0);
        require(!Set.of("TERMINATED","CANCELLED","SCRAP_HOLD").contains(work.get("status")),"已终止或冻结工单不能执行质检");return work;
    }
    private List<Map<String,Object>> pending(long workOrder){
        return db.queryForList("SELECT t.id task_id,t.task_no,t.product_id,t.product_name,t.quantity,c.operation_id,o.name operation_name,r.code route_code FROM mm_task_context c JOIN t_production_task t ON t.id=c.task_id JOIN mm_operation o ON o.id=c.operation_id JOIN mm_route r ON r.id=o.route_id WHERE c.work_order_id=? AND c.requires_qc=1 AND t.task_status=3 ORDER BY c.sequence_no,t.id",workOrder);
    }
    private List<Map<String,Object>> items(long template){return db.queryForList("SELECT i.* FROM mm_qc_line l JOIN mm_qc_item i ON i.id=l.item_id WHERE l.template_id=? ORDER BY l.id",template);}
    private Map<String,Object> template(Map<String,Object> task,long actor){
        long product=id(task.get("product_id")),operation=id(task.get("operation_id"));
        String code="QC-AUTO-P"+product+"-OP"+operation;
        String hasItems=" AND EXISTS (SELECT 1 FROM mm_qc_line l JOIN mm_qc_item i ON i.id=l.item_id WHERE l.template_id=q.id)";
        var candidates=db.queryForList(
                "SELECT q.* FROM mm_qc_template q WHERE q.kind='PROCESS' AND q.product_id=? AND q.operation_id=? AND q.phase IN ('FINAL','LAST')"
                +hasItems+" ORDER BY CASE WHEN q.code=? THEN 1 ELSE 0 END,q.id DESC LIMIT 1",product,operation,code);
        if(!candidates.isEmpty())return candidates.get(0);
        boolean whole=String.valueOf(task.get("route_code")).startsWith("SINGLE-PRODUCT-");
        var sources=db.queryForList("SELECT q.* FROM mm_qc_template q WHERE q.kind='PROCESS' AND q.product_id=? AND q.phase IN ('FINAL','LAST')"
                +(whole?"":" AND q.operation_id IS NULL")+hasItems+" ORDER BY q.id DESC",product);
        Set<Long> sourceOperations=new HashSet<>(),checks=new LinkedHashSet<>();
        for(var source:sources){
            long sourceOperation=id(source.get("operation_id"));
            if(whole&&sourceOperation==operation)continue;
            if(!sourceOperations.add(sourceOperation))continue;
            for(var item:items(id(source.get("id"))))checks.add(id(item.get("id")));
        }
        if(checks.isEmpty())checks.addAll(defaultItems(task,product,code,whole));

        var existing=db.queryForList("SELECT * FROM mm_qc_template WHERE code=?",code);
        long template;
        if(existing.isEmpty()){
            String name=String.valueOf(task.get("product_name"))+" · "+task.get("operation_name")+"最终检验";
            if(name.length()>100)name=name.substring(0,100);
            db.update("INSERT INTO mm_qc_template(code,name,product_id,kind,version,operation_id,phase) VALUES(?,?,?,'PROCESS','AUTO-1',?,'FINAL')",code,name,product,operation);
            template=id(db.queryForMap("SELECT id FROM mm_qc_template WHERE code=?",code).get("id"));
        }else{
            var current=existing.get(0);
            require(id(current.get("product_id"))==product&&id(current.get("operation_id"))==operation
                    &&"PROCESS".equals(current.get("kind"))&&Set.of("FINAL","LAST").contains(current.get("phase")),
                    "自动检验模板编号冲突，请联系管理员");
            template=id(current.get("id"));
        }
        for(long item:checks)db.update("INSERT INTO mm_qc_line(template_id,item_id) VALUES(?,?)",template,item);
        db.update("INSERT INTO mm_audit(actor_id,resource,action,record_id) VALUES(?,'qc-templates','GENERATE_FOR_WORK_ORDER',?)",actor,template);
        return db.queryForMap("SELECT * FROM mm_qc_template WHERE id=?",template);
    }
    private List<Long> defaultItems(Map<String,Object> task,long product,String code,boolean whole){
        if(!whole){
            String operation=Objects.toString(task.get("operation_name"),"当前工序");
            return List.of(defaultItem(code+"-OUTPUT","工序作业结果",
                    "按「"+operation+"」的作业要求核对实际产出，记录观察或测量结果，并据此判定。"));
        }
        List<Long> checks=new ArrayList<>();
        checks.add(defaultItem(code+"-VISUAL","成品外观与标识",
                "核对成品型号和标识与工单一致，检查外观有无可见损伤或缺件，并记录实际发现。"));
        String spec=db.queryForObject("SELECT specification FROM t_product WHERE id=?",String.class,product);
        if(spec!=null&&!spec.isBlank()){
            checks.add(defaultItem(code+"-SPEC","成品规格与功能",
                    "按产品档案逐项核对并记录实际结果："+spec.strip()));
        }
        return checks;
    }
    private long defaultItem(String code,String name,String standard){
        var existing=db.queryForList("SELECT id FROM mm_qc_item WHERE code=?",code);
        if(!existing.isEmpty())return id(existing.get(0).get("id"));
        db.update("INSERT INTO mm_qc_item(code,name,standard,data_type) VALUES(?,?,?,'TEXT')",code,name,standard);
        return id(db.queryForMap("SELECT id FROM mm_qc_item WHERE code=?",code).get("id"));
    }
    @Transactional
    public Map<String,Object> prepare(long workOrder,long actor){
        var work=work(workOrder);var tasks=pending(workOrder);List<Map<String,Object>> result=new ArrayList<>();
        for(var task:tasks){
            var template=template(task,actor);var checklist=items(id(template.get("id")));
            var row=new LinkedHashMap<>(task);row.put("template_id",template.get("id"));row.put("template_name",template.get("name"));row.put("items",checklist);result.add(row);
        }
        return Map.of("work_order",work,"tasks",result);
    }
    @Transactional(rollbackFor=Exception.class)
    public List<Map<String,Object>> inspect(long workOrder,Map<String,Object> input,long actor)throws Exception{
        work(workOrder);require(input.get("tasks") instanceof List,"请先生成工单质检项目");var submitted=(List<?>)input.get("tasks");
        require(!submitted.isEmpty()&&submitted.size()<=200,"请选择1至200个待检任务");
        Map<Long,Map<String,Object>> available=new HashMap<>();for(var task:pending(workOrder))available.put(id(task.get("task_id")),task);
        Set<Long> ids=new HashSet<>();
        for(Object raw:submitted){require(raw instanceof Map,"质检任务格式无效");var row=(Map<?,?>)raw;long taskId=id(row.get("task_id"));require(ids.add(taskId)&&available.containsKey(taskId),"待检任务已变化或不属于当前工单，请重新生成质检项目");
            var task=available.get(taskId);require(db.queryForObject("SELECT COUNT(*) FROM mm_qc_template WHERE id=? AND product_id=? AND operation_id=? AND kind='PROCESS' AND phase IN ('FINAL','LAST')",Integer.class,id(row.get("template_id")),task.get("product_id"),task.get("operation_id"))==1,"检测模板与任务产品或工序不匹配");
            require(row.get("qualified_quantity")!=null&&row.get("results") instanceof Map,"请填写各任务的合格数量和实际检测结果");
        }
        List<Map<String,Object>> results=new ArrayList<>();
        for(Object raw:submitted){var row=(Map<?,?>)raw;var task=available.get(id(row.get("task_id")));var values=new LinkedHashMap<String,Object>();values.put("template_id",row.get("template_id"));values.put("source_type","TASK");values.put("source_id",row.get("task_id"));values.put("quantity",task.get("quantity"));values.put("qualified_quantity",row.get("qualified_quantity"));values.put("results",row.get("results"));results.add(foundation.inspect(values,actor));}
        return results;
    }
}
