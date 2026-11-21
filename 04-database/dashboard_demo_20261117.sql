-- Demonstration data for the local MES dashboards.
START TRANSACTION;
SET @actor=(SELECT MIN(id) FROM t_user WHERE status=1 AND deleted=0);
INSERT INTO t_customer(customer_code,customer_name,status) VALUES ('DEMO-DASH-C1','演示客户 · 星河办公设备','ACTIVE');
SET @customer=LAST_INSERT_ID();
INSERT INTO t_supplier(supplier_code,supplier_name,status,remark) VALUES ('DEMO-DASH-S1','演示供应商 · 精密电子',1,'看板演示');
SET @supplier=LAST_INSERT_ID();

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261111-PL',6,'A100 鼠标（演示）',480,480,'2026-11-11','2026-11-11',2,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261111-WO',@plan,1,1,480,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'PRODUCTION_COMPLETED',@actor,'2026-11-11 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261111-TK',@plan,4,6,'A100 鼠标（演示）',480,2,'2026-11-11 08:00:00','2026-11-11 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261111-QC',1,'FINAL','TASK',@task,480,467,JSON_ARRAY(),'RELEASED',@actor,'2026-11-11 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261111-SO',@customer,'2026-11-11',DATE_ADD('2026-11-11',INTERVAL 5 DAY),27840,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,480,58,27840);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261111-PO',@supplier,@sale,'2026-11-11',DATE_ADD('2026-11-11',INTERVAL 2 DAY),11520,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,480,24,11520);

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261112-PL',6,'A100 鼠标（演示）',525,525,'2026-11-12','2026-11-12',2,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261112-WO',@plan,1,1,525,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'PRODUCTION_COMPLETED',@actor,'2026-11-12 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261112-TK',@plan,4,6,'A100 鼠标（演示）',525,2,'2026-11-12 08:00:00','2026-11-12 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261112-QC',1,'FINAL','TASK',@task,525,511,JSON_ARRAY(),'RELEASED',@actor,'2026-11-12 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261112-SO',@customer,'2026-11-12',DATE_ADD('2026-11-12',INTERVAL 5 DAY),30450,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,525,58,30450);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261112-PO',@supplier,@sale,'2026-11-12',DATE_ADD('2026-11-12',INTERVAL 2 DAY),12600,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,525,24,12600);

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261113-PL',6,'A100 鼠标（演示）',570,570,'2026-11-13','2026-11-13',2,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261113-WO',@plan,1,1,570,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'PRODUCTION_COMPLETED',@actor,'2026-11-13 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261113-TK',@plan,4,6,'A100 鼠标（演示）',570,2,'2026-11-13 08:00:00','2026-11-13 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261113-QC',1,'FINAL','TASK',@task,570,555,JSON_ARRAY(),'RELEASED',@actor,'2026-11-13 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261113-SO',@customer,'2026-11-13',DATE_ADD('2026-11-13',INTERVAL 5 DAY),33060,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,570,58,33060);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261113-PO',@supplier,@sale,'2026-11-13',DATE_ADD('2026-11-13',INTERVAL 2 DAY),13680,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,570,24,13680);

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261114-PL',6,'A100 鼠标（演示）',615,615,'2026-11-14','2026-11-14',2,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261114-WO',@plan,1,1,615,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'PRODUCTION_COMPLETED',@actor,'2026-11-14 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261114-TK',@plan,4,6,'A100 鼠标（演示）',615,2,'2026-11-14 08:00:00','2026-11-14 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261114-QC',1,'FINAL','TASK',@task,615,599,JSON_ARRAY(),'RELEASED',@actor,'2026-11-14 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261114-SO',@customer,'2026-11-14',DATE_ADD('2026-11-14',INTERVAL 5 DAY),35670,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,615,58,35670);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261114-PO',@supplier,@sale,'2026-11-14',DATE_ADD('2026-11-14',INTERVAL 2 DAY),14760,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,615,24,14760);

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261115-PL',6,'A100 鼠标（演示）',660,660,'2026-11-15','2026-11-15',2,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261115-WO',@plan,1,1,660,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'PRODUCTION_COMPLETED',@actor,'2026-11-15 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261115-TK',@plan,4,6,'A100 鼠标（演示）',660,2,'2026-11-15 08:00:00','2026-11-15 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261115-QC',1,'FINAL','TASK',@task,660,642,JSON_ARRAY(),'RELEASED',@actor,'2026-11-15 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261115-SO',@customer,'2026-11-15',DATE_ADD('2026-11-15',INTERVAL 5 DAY),38280,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,660,58,38280);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261115-PO',@supplier,@sale,'2026-11-15',DATE_ADD('2026-11-15',INTERVAL 2 DAY),15840,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,660,24,15840);

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261116-PL',6,'A100 鼠标（演示）',705,705,'2026-11-16','2026-11-16',2,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261116-WO',@plan,1,1,705,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'PRODUCTION_COMPLETED',@actor,'2026-11-16 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261116-TK',@plan,4,6,'A100 鼠标（演示）',705,2,'2026-11-16 08:00:00','2026-11-16 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261116-QC',1,'FINAL','TASK',@task,705,686,JSON_ARRAY(),'RELEASED',@actor,'2026-11-16 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261116-SO',@customer,'2026-11-16',DATE_ADD('2026-11-16',INTERVAL 5 DAY),40890,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,705,58,40890);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261116-PO',@supplier,@sale,'2026-11-16',DATE_ADD('2026-11-16',INTERVAL 2 DAY),16920,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,705,24,16920);

INSERT INTO t_production_plan(plan_no,product_id,product_name,plan_quantity,completed_quantity,start_date,end_date,plan_status,create_by)
VALUES('DEMO-DASH-261117-PL',6,'A100 鼠标（演示）',750,640,'2026-11-17','2026-11-17',1,@actor);
SET @plan=LAST_INSERT_ID();
INSERT INTO mm_work_order(code,plan_id,bom_id,route_id,quantity,bom_snapshot,route_snapshot,status,created_by,created_at)
VALUES('DEMO-DASH-261117-WO',@plan,1,1,750,JSON_OBJECT('id',1),JSON_OBJECT('id',1),'IN_PROGRESS',@actor,'2026-11-17 08:00:00');
SET @work=LAST_INSERT_ID();
INSERT INTO t_production_task(task_no,plan_id,task_type,product_id,product_name,quantity,task_status,start_time,end_time,remark)
VALUES('DEMO-DASH-261117-TK',@plan,4,6,'A100 鼠标（演示）',640,2,'2026-11-17 08:00:00','2026-11-17 11:00:00','看板演示');
SET @task=LAST_INSERT_ID();
INSERT INTO mm_task_context(task_id,work_order_id,operation_id,sequence_no,requires_qc,is_terminal,station_id)
VALUES(@task,@work,4,4,1,1,4);
INSERT INTO mm_inspection(code,template_id,kind,source_type,source_id,quantity,qualified_quantity,results,status,actor_id,created_at)
VALUES('DEMO-DASH-261117-QC',1,'FINAL','TASK',@task,640,623,JSON_ARRAY(),'RELEASED',@actor,'2026-11-17 11:00:00');
INSERT INTO t_sales_order(so_no,customer_id,order_date,delivery_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261117-SO',@customer,'2026-11-17',DATE_ADD('2026-11-17',INTERVAL 5 DAY),43500,'CONFIRMED','看板演示',@actor);
SET @sale=LAST_INSERT_ID();
INSERT INTO t_sales_order_item(so_id,product_id,quantity,unit_price,amount) VALUES(@sale,6,750,58,43500);
INSERT INTO t_purchase_order(po_no,supplier_id,sales_order_id,order_date,expected_date,total_amount,status,remark,created_by)
VALUES('DEMO-DASH-261117-PO',@supplier,@sale,'2026-11-17',DATE_ADD('2026-11-17',INTERVAL 2 DAY),18000,'APPROVED','看板演示',@actor);
SET @purchase=LAST_INSERT_ID();
INSERT INTO t_purchase_order_item(po_id,material_id,quantity,unit_price,amount) VALUES(@purchase,1,750,24,18000);

COMMIT;
