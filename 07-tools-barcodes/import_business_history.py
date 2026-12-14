"""Transactional, traceable synthetic history for the existing A100 factory.

Requires MYSQL_PWD in the process environment. Never persists credentials.
No production/customer/biometric secrets are exported by the report.
Only the explicitly approved DEMO-DASH-* fixture graph is removed.
All generated documents are synthetic history, not evidence of actual trading.
"""
import argparse
from collections import defaultdict
import datetime as dt
from decimal import Decimal
import json
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
MYSQL = Path(r'D:\Program Files\MySQL\MySQL Server 8.3\bin\mysql.exe')
RUN = 'A100-202611-v1'


def quote(v):
    if v is None:
        return 'NULL'
    if isinstance(v, (int, float, Decimal)):
        return str(v)
    if isinstance(v, (dict, list)):
        v = json.dumps(v, ensure_ascii=False, default=str)
    return "'" + str(v).replace('\\', '\\\\').replace("'", "''") + "'"


def sql(text, database):
    r = subprocess.run([str(MYSQL), '-h', '127.0.0.1', '-u', 'root', '-N',
                        '--batch', '--raw', '--default-character-set=utf8mb4', database],
                       input=text.encode('utf8'), capture_output=True)
    if r.returncode:
        raise RuntimeError(r.stderr.decode('utf8', errors='replace'))
    return r.stdout.decode('utf8').strip()


def rows(table, database, where='1=1'):
    cols = sql(f"SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME={quote(table)} ORDER BY ORDINAL_POSITION", database).splitlines()
    args = ','.join(quote(c)+',`'+c+'`' for c in cols)
    return [json.loads(s) for s in sql(f'SELECT JSON_OBJECT({args}) FROM `{table}` WHERE {where}', database).splitlines() if s]


class Import:
    def __init__(self, database):
        self.db = database
        self.commands = ['SET NAMES utf8mb4;', 'START TRANSACTION;', 'SELECT id FROM mm_guard WHERE id=1 FOR UPDATE;']
        self.next_ids = {}
        self.counts = defaultdict(int)
        self.stock = defaultdict(Decimal)
        self.last_move = {}
        self.line = defaultdict(Decimal)
        self.lots = {}
        self.report = {'run': RUN, 'synthetic': True, 'database': database, 'orders': [], 'checks': []}
        self.materials = {r['id']: r for r in rows('t_material', database)}
        self.people = {int(r['role_id']): r for r in rows('t_user', database, 'deleted=0')}
        self.actor = self.people[9]['id']
        self.manager = self.people[1]['id']
        self.worker = self.people[3]['id']
        self.qc = self.people[4]['id']
        self.store = self.people[5]['id']
        self.buyer = self.people[6]['id']
        self.sales = self.people[7]['id']
        self.wh = {r['warehouse_code']: r['id'] for r in rows('t_warehouse', database)}
        self.rm, self.wip, self.fg = [self.wh['WH-A100-'+s] for s in ['RM', 'LINE', 'FG']]
        self.loc = {r['warehouse_id']: r['id'] for r in rows('t_location', database, 'is_deleted=0')}
        self.ops = sorted(rows('mm_operation', database, 'route_id=1'), key=lambda r: r['sequence_no'])
        self.bom = rows('mm_bom_line', database, 'bom_id=1')
        self.raw = {2: 1, 3: 1, 4: 1, 5: 2, 6: 1, 7: 1, 8: 1, 9: 1, 10: 4, 11: 1, 12: 1, 13: 1}
        self.price = {2: 1.85, 3: 1.65, 4: 8.60, 5: .68, 6: 1.28, 7: 2.45, 8: .82, 9: .46, 10: .04, 11: .28, 12: .14, 13: 1.05}
        for r in rows('t_inventory', database, 'is_deleted=0'):
            self.stock[(r['warehouse_id'], r['location_id'], r['material_id'], r['lot_id'])] += Decimal(str(r['quantity']))
        assert not any(self.stock.values()), 'Existing warehouse balance requires a separate opening-balance reconciliation'
        self.qitems = rows('mm_qc_item', database)
        self.qlines = rows('mm_qc_line', database)

    def emit(self, s):
        self.commands.append(s.rstrip(';')+';')

    def insert(self, table, **v):
        if table not in self.next_ids:
            self.next_ids[table] = int(sql(f'SELECT COALESCE(MAX(id),0)+1 FROM `{table}`', self.db))
        rid = self.next_ids[table]
        self.next_ids[table] += 1
        v = {'id': rid, **v}
        self.emit(f'INSERT INTO `{table}` ('+','.join('`'+c+'`' for c in v)+') VALUES ('+','.join(quote(x) for x in v.values())+')')
        self.counts[table] += 1
        return rid

    def cleanup(self):
        # Exact fixture prefix, never a blanket reset or a cascade over employee data.
        self.emit("CREATE TEMPORARY TABLE old_plans AS SELECT id FROM t_production_plan WHERE plan_no LIKE 'DEMO-DASH-%'")
        self.emit("CREATE TEMPORARY TABLE old_tasks AS SELECT id FROM t_production_task WHERE plan_id IN(SELECT id FROM old_plans)")
        self.emit("CREATE TEMPORARY TABLE old_work AS SELECT id FROM mm_work_order WHERE code LIKE 'DEMO-DASH-%'")
        self.emit("CREATE TEMPORARY TABLE old_checks AS SELECT id FROM mm_inspection WHERE code LIKE 'DEMO-DASH-%'")
        self.emit("CREATE TEMPORARY TABLE old_sales AS SELECT id FROM t_sales_order WHERE so_no LIKE 'DEMO-DASH-%'")
        self.emit("CREATE TEMPORARY TABLE old_purchase AS SELECT id FROM t_purchase_order WHERE po_no LIKE 'DEMO-DASH-%'")
        # Stop rather than deleting any warehouse evidence if fixture data was subsequently used.
        self.emit('CREATE TEMPORARY TABLE import_assertion (violations INT CHECK(violations=0))')
        self.emit("INSERT INTO import_assertion SELECT COUNT(*) FROM mm_document WHERE source_id IN(SELECT id FROM old_work) AND kind IN('LINE_ISSUE','LINE_RETURN','PRODUCTION_RECEIPT')")
        for table, condition in [
            ('mm_rework', 'nc_id IN(SELECT id FROM mm_nc WHERE inspection_id IN(SELECT id FROM old_checks))'),
            ('mm_nc', 'inspection_id IN(SELECT id FROM old_checks)'),
            ('mm_inspection', 'id IN(SELECT id FROM old_checks)'),
            ('mm_report_sheet', 'task_id IN(SELECT id FROM old_tasks)'),
            ('t_production_report_item', 'report_id IN(SELECT id FROM t_production_report WHERE task_id IN(SELECT id FROM old_tasks))'),
            ('t_production_report', 'task_id IN(SELECT id FROM old_tasks)'),
            ('t_quality_check', 'task_id IN(SELECT id FROM old_tasks)'),
            ('mm_qc_todo', 'task_id IN(SELECT id FROM old_tasks)'),
            ('mm_auto_event', 'task_id IN(SELECT id FROM old_tasks)'),
            ('mm_task_slot', 'task_id IN(SELECT id FROM old_tasks)'),
            ('mm_task_context', 'task_id IN(SELECT id FROM old_tasks)'),
            ('t_production_task', 'id IN(SELECT id FROM old_tasks)'),
            ('mm_work_consumption', 'work_order_id IN(SELECT id FROM old_work)'),
            ('mm_work_output', 'work_order_id IN(SELECT id FROM old_work)'),
            ('mm_work_material', 'work_order_id IN(SELECT id FROM old_work)'),
            ('mm_work_product', 'work_order_id IN(SELECT id FROM old_work)'),
            ('mm_work_order', 'id IN(SELECT id FROM old_work)'),
            ('t_production_plan', 'id IN(SELECT id FROM old_plans)'),
            ('t_purchase_order_item', 'po_id IN(SELECT id FROM old_purchase)'),
            ('t_purchase_order', 'id IN(SELECT id FROM old_purchase)'),
            ('t_sales_order_item', 'so_id IN(SELECT id FROM old_sales)'),
            ('t_sales_order', 'id IN(SELECT id FROM old_sales)'),
            ('t_customer', "customer_code LIKE 'DEMO-DASH-%'"),
            ('t_supplier', "supplier_code LIKE 'DEMO-DASH-%'"),
        ]:
            self.emit(f'DELETE FROM {table} WHERE {condition}')

    def masters(self):
        self.shift=self.insert('mm_shift',code='DAY-OT-A100',name='白班（含加班，午休1小时）',start_time='08:00:00',end_time='18:00:00')
        self.team=self.insert('mm_team',code='TEAM-A100-B',name='A100装配生产班',leader_id=self.worker)
        self.insert('mm_member',team_id=self.team,user_id=self.worker)
        self.semi = self.insert('t_material', material_code='MAT-SEMI-QA-A100', material_name='A100待包装整机', material_type=2,
                               unit='只', specification='总装电测合格，待贴标装盒', safety_stock=0, current_stock=0, sourcing_mode='MAKE')
        self.materials[self.semi] = dict(id=self.semi, material_code='MAT-SEMI-QA-A100', material_name='A100待包装整机', unit='只')
        self.consume = [{4:1,5:2,6:1,7:1}, {2:1,3:1,8:1,9:1,10:4}, {14:1,15:1}, {self.semi:1,11:1,12:1,13:1}]
        self.outputs = [14,15,self.semi,16]
        # Freeze the same explicit multi-level operation model in master data and in each work order.
        assert not rows('mm_task_consumption', self.db), 'Review existing operation consumption before changing it'
        for j, op in enumerate(self.ops):
            op['output_material_id'] = self.outputs[j]
            self.emit(f"UPDATE mm_operation SET output_material_id={self.outputs[j]} WHERE id={op['id']}")
            for mid, per in self.consume[j].items():
                self.insert('mm_task_consumption', operation_id=op['id'], material_id=mid, quantity_per_unit=per)
        additions=[('QC-IN-IDENTITY','来料规格与批次','物料规格、供应商批次与采购订单一致','TEXT',None,None),('QC-IN-APPEARANCE','来料外观包装','无破损、受潮、氧化及变形','TEXT',None,None),('QC-IN-SPEC','来料封样核对','按对应物料图纸与封样核对','TEXT',None,None),('QC-GAP-A100','壳体装配间隙/mm','间隙0.10至0.35mm','NUMBER',.10,.35),('QC-CURRENT-A100','USB工作电流/mA','工作电流15至35mA','NUMBER',15,35),('QC-PACK-A100','铭牌与装箱核对','型号、条码、数量与客户订单一致','TEXT',None,None)]
        extra={}
        for code,name,standard,typ,lo,hi in additions:
            iid=self.insert('mm_qc_item',code=code,name=name,standard=standard,data_type=typ,lower_limit=lo,upper_limit=hi)
            item=dict(id=iid,code=code,name=name,standard=standard,data_type=typ,lower_limit=lo,upper_limit=hi)
            self.qitems.append(item);extra[code]=iid
        # Raw plastic/labels cannot be subjected to finished-mouse USB or cursor tests.
        self.emit('DELETE FROM mm_qc_line WHERE template_id=1')
        self.qlines=[r for r in self.qlines if r['template_id']!=1]
        for code in ['QC-IN-IDENTITY','QC-IN-APPEARANCE','QC-IN-SPEC']:
            self.insert('mm_qc_line',template_id=1,item_id=extra[code]);self.qlines.append(dict(template_id=1,item_id=extra[code]))
        sets=[[1,2,3],[1,extra['QC-GAP-A100']],[1,2,3,4,extra['QC-CURRENT-A100']],[1,extra['QC-PACK-A100']]]
        self.optemplates=[]
        for j,op in enumerate(self.ops):
            template=self.insert('mm_qc_template',code=f'QC-A100-OP{j+1}-V2',name=op['name']+'检验',product_id=6,kind='PROCESS',version='2.0',operation_id=op['id'],phase='FINAL')
            self.optemplates.append(template)
            for iid in sets[j]:
                self.insert('mm_qc_line',template_id=template,item_id=iid);self.qlines.append(dict(template_id=template,item_id=iid))
        specs = {2:'ABS哑黑上盖；图纸A100-H01 Rev.C',3:'ABS下盖；图纸A100-H02 Rev.C',4:'1200DPI USB光学PCBA；固件1.3',5:'3脚微动开关；操作力0.6N',6:'11mm滚轮编码器；24脉冲',7:'USB-A屏蔽线；长度1.5m',8:'橡胶滚轮及轴组件',9:'光学透镜；镜面无划伤',10:'M2×6自攻螺钉；发黑',11:'PTFE脚贴；每套4片',12:'A100底部铭牌；条码可读',13:'彩盒145×95×45mm；含说明书'}
        for mid in self.raw:
            self.emit(f"UPDATE t_material SET specification={quote(specs[mid])},safety_stock={self.raw[mid]*240},max_stock={self.raw[mid]*1800},sourcing_mode='BUY' WHERE id={mid}")
        vendors = [('SUP-26031','昆山禾川精密塑胶有限公司','周明远','昆山市高新区'),('SUP-26032','苏州拓芯电子科技有限公司','陆佳宁','苏州市吴中区'),('SUP-26033','嘉兴启禾包装制品有限公司','沈静怡','嘉兴市秀洲区')]
        self.vendors=[]
        for code,name,person,address in vendors:
            self.vendors.append(self.insert('t_supplier',supplier_code=code,supplier_name=name,contact_person=person,address=address,remark='按订单图纸版本供货，批次可追溯'))
        names=['杭州云栖办公设备有限公司','南京禾序信息科技有限公司','合肥远澄商贸有限公司','成都启衡数码有限公司','武汉知行办公用品有限公司','苏州简川电子商务有限公司']
        self.customers=[]
        for i,name in enumerate(names):
            self.customers.append(self.insert('t_customer',customer_code=f'CUS-260{41+i}',customer_name=name,contact_person=['陈悦','许航','林嘉','方宁','顾涵','陆晨'][i],email=f'procurement{i+1}@example.com',address=['杭州市滨江区','南京市雨花台区','合肥市蜀山区','成都市武侯区','武汉市洪山区','苏州市工业园区'][i],status='1'))
        self.report['provenance']='企业、交易、检验数值均为合成；不得作为真实交易、财务或质量凭证。'

    def lot(self, mid, code, time):
        key=(mid,code)
        if key not in self.lots:
            self.lots[key]=self.insert('t_lot',material_id=mid,lot_no=code,production_date=time,created_at=time,updated_at=time)
        return self.lots[key]

    def movement(self, wh, mid, lot, qty, kind, source, no, time):
        qty=Decimal(str(qty));key=(wh,self.loc[wh],mid,lot)
        before=self.stock[key];after=before+qty
        assert after>=0,(key,before,qty,kind)
        self.stock[key]=after
        self.last_move[key]=max(time,self.last_move.get(key,time))
        self.insert('t_inventory_transaction',transaction_no=f'TRX-2611-{self.counts["t_inventory_transaction"]+1:06}',transaction_type='IN' if qty>0 else 'OUT',business_type=kind,source_order_id=source,source_order_no=no,warehouse_id=wh,location_id=self.loc[wh],material_id=mid,lot_id=lot,quantity=abs(qty),before_quantity=before,after_quantity=after,created_by=self.store,created_at=time,remark='历史业务关联导入 '+RUN)

    def line_move(self, wo, mid, lot, qty, kind, source, time):
        qty=Decimal(str(qty));key=(wo,mid,lot)
        self.line[key]+=qty
        assert self.line[key]>=0,(key,qty,kind)
        self.insert('mm_line_movement',work_order_id=wo,material_id=mid,lot_id=lot,quantity=qty,kind=kind,source_id=source,created_at=time)
        self.movement(self.wip,mid,lot,qty,'WIP_'+kind,source,f'LINE-{kind}-{wo}-{source}',time)

    def results(self, template, text, fail=False):
        ids={r['item_id'] for r in self.qlines if r['template_id']==template}
        result=[]
        for item in self.qitems:
            if item['id'] not in ids:continue
            failed=fail and item['code'] in ('QC-KEY','QC-IN-APPEARANCE')
            values={'QC-VISUAL':'表面无裂纹、装配到位，螺钉无缺失','QC-USB':'USB枚举正常，连续插拔5次均识别','QC-KEY':'左右键各触发20次，滚轮正反转均响应','QC-MOVE':'标准鼠标垫横向、纵向移动，指针无跳点','QC-IN-IDENTITY':'物料编号、规格及供方批次与采购单一致','QC-IN-APPEARANCE':'外包装完整，无受潮、氧化及变形','QC-IN-SPEC':'按本物料图纸及封样核对，主要尺寸与材质符合要求','QC-PACK-A100':'型号A100，条码可读，箱内数量与装箱单一致'}
            actual=text if failed else values.get(item['code'],text)
            if item['data_type']=='NUMBER':
                lo=Decimal(str(item['lower_limit'] or 0));hi=Decimal(str(item['upper_limit'] or 10))
                fraction=Decimal(35+(self.counts['mm_inspection']*7+self.counts['mm_document_check']*3)%31)/100
                actual=float(round(lo+(hi-lo)*fraction,3))
            result.append({'item':item,'actual':actual,'result':'FAIL' if failed else 'PASS'})
        assert result
        return result

    def document(self, kind, source, wh, lines, time, name, qc=True, blocked=False):
        code=f'{dict(PURCHASE_RECEIPT="GR",LINE_ISSUE="MI",LINE_RETURN="MR",PRODUCTION_RECEIPT="FG",SALES_SHIPMENT="DN")[kind]}-{time[:10].replace("-","")}-{self.counts["mm_document"]+1:03}'
        did=self.insert('mm_document',code=code,kind=kind,source_id=source,warehouse_id=wh,status='CONFIRMED' if blocked else 'POSTED',reason=name,actor_id=self.store,created_at=time,posted_at=None if blocked else time,name=name,business_date=time[:10])
        for mid,lot,qty in lines:
            lid=self.insert('mm_document_line',document_id=did,material_id=mid,lot_id=lot,location_id=self.loc[wh],quantity=qty,entered_quantity=qty)
            if kind in ('PURCHASE_RECEIPT','SALES_SHIPMENT') and qc:
                template=1 if kind=='PURCHASE_RECEIPT' else 3
                findings=self.results(template,'端子镀层局部氧化，隔离待供应商确认' if blocked else ('按图纸及封样核对，尺寸、外观和批次标识符合要求' if template==1 else 'USB枚举、左右键及滚轮功能正常，条码与装箱数量一致'),blocked)
                self.insert('mm_document_check',line_id=lid,template_id=template,quantity=qty,qualified_quantity=0 if blocked else qty,results=findings,status='BLOCKED' if blocked else 'RELEASED',actor_id=self.qc,created_at=time)
                # Batch release and sampling records are separate: sample failure holds the whole receipt.
                sample=min(int(qty),32);bad=3 if blocked else 0
                inspection=self.insert('t_qc_inspection',inspection_no=f'IQC-{did:04}-{lid:04}' if template==1 else f'OQC-{did:04}-{lid:04}',inspection_type='INCOMING' if template==1 else 'FINISHED',source_order_id=source,source_order_no=code,sample_quantity=sample,qualified_quantity=sample-bad,defective_quantity=bad,result='UNQUALIFIED' if blocked else 'QUALIFIED',remark=f'{code}；物料{mid}；批次ID {lot}；抽样检查，结论关联本次仓储单据',created_by=self.qc,created_at=time,updated_at=time,qualified_rate=round((sample-bad)*100/sample,2),defect_reason='端子氧化3件，整批隔离' if blocked else None,handle_method='隔离待供应商分析，不得入库' if blocked else '批次放行',business_status='BLOCKED' if blocked else 'ALLOW_STOCK_IN' if template==1 else 'ALLOW_FINISHED_STOCK_IN')
                # The legacy model sums sample counts across detail rows. One row per material/lot
                # avoids counting the same 32 physical samples once for each checklist criterion.
                self.insert('t_qc_inspection_item',inspection_id=inspection,material_id=mid,lot_id=lot,sample_quantity=sample,qualified_quantity=sample-bad,defective_quantity=bad,inspection_item='来料批次综合检查' if template==1 else '出货批次综合检查',inspection_standard='；'.join(f['item']['standard'] for f in findings),actual_value='；'.join(f['item']['name']+'：'+str(f['actual']) for f in findings),item_result='UNQUALIFIED' if blocked else 'QUALIFIED',defect_reason='端子氧化' if blocked else None,handle_method='整批隔离' if blocked else '符合要求')
        if blocked:return did
        incoming=kind in ('PURCHASE_RECEIPT','LINE_RETURN','PRODUCTION_RECEIPT')
        table='t_stock_in' if incoming else 't_stock_out';fk='stock_in_id' if incoming else 'stock_out_id'
        sid=self.insert(table,**{('stock_in_no' if incoming else 'stock_out_no'):code,('stock_in_type' if incoming else 'stock_out_type'):kind},warehouse_id=wh,source_order_id=source,source_order_no=code,total_quantity=sum(q for m,l,q in lines),status='COMPLETED',remark=name,created_by=self.store,created_at=time,updated_at=time)
        for mid,lot,qty in lines:
            self.insert(table+'_item',**{fk:sid},material_id=mid,lot_id=lot,quantity=qty,location_id=self.loc[wh])
            self.movement(wh,mid,lot,qty if incoming else -qty,kind,sid,code,time)
            if kind in ('LINE_ISSUE','LINE_RETURN','PRODUCTION_RECEIPT'):
                self.line_move(source,mid,lot,qty if kind=='LINE_ISSUE' else -qty,kind,did,time)
        return did

    def supply(self):
        # Five staggered replenishments: pack-size rounding, not arbitrary stock balances.
        self.rawlots=defaultdict(list)
        self.pending_receipts=[]
        for wave,(day,base) in enumerate([('2026-10-24',450),('2026-11-02',450),('2026-11-09',450),('2026-11-16',450),('2026-11-23',600)]):
            for group in range(3):
                mids=[m for m in self.raw if (0 if m in [2,3,8,9,10] else 2 if m in [11,12,13] else 1)==group]
                amounts={m:((base*self.raw[m]+99)//100)*100 for m in mids}
                total=sum(Decimal(str(self.price[m]))*q for m,q in amounts.items())
                po=self.insert('t_purchase_order',po_no=f'PO-{day.replace("-","")}-{group+1:02}',supplier_id=self.vendors[group],order_date=(dt.date.fromisoformat(day)-dt.timedelta(days=5)).isoformat(),expected_date=day,total_amount=total,status='COMPLETED',remark='A100滚动备料；按包装倍数订购，来料检验后入库',created_by=self.buyer,created_at=(dt.date.fromisoformat(day)-dt.timedelta(days=5)).isoformat()+' 09:10:00',updated_at=day+(' 14:20:00' if wave==1 and group==1 else ' 10:10:00'))
                lines=[]
                for m,q in amounts.items():
                    self.insert('t_purchase_order_item',po_id=po,material_id=m,quantity=q,unit_price=self.price[m],amount=Decimal(str(self.price[m]))*q,received_quantity=q)
                    lot=self.lot(m,f'RM-{day.replace("-","")}-{m:03}',day+' 09:00:00');self.rawlots[m].append((lot,day));lines.append((m,lot,q))
                # One actual split delivery on the electronics order.
                if wave==1 and group==1:
                    for part in range(2):
                        self.document('PURCHASE_RECEIPT',po,self.rm,[(m,l,q//2) for m,l,q in lines],day+(' 10:10:00' if part==0 else ' 14:20:00'),'电子件分批到货，第'+str(part+1)+'批，按合格批次入库')
                else:self.document('PURCHASE_RECEIPT',po,self.rm,lines,day+' 10:10:00','A100'+['塑胶五金','电子线材','标签包装'][group]+'来料入库')
        # Late-November supplier receipt held by IQC, not available inventory.
        day='2026-11-28';mid=7;qty=300
        po=self.insert('t_purchase_order',po_no='PO-20261125-04',supplier_id=self.vendors[1],order_date='2026-11-25',expected_date=day,total_amount=735,status='APPROVED',remark='端子镀层异常批次待供应商8D回复，未计入可用库存',created_by=self.buyer,created_at='2026-11-25 09:30:00')
        self.insert('t_purchase_order_item',po_id=po,material_id=mid,quantity=qty,unit_price=2.45,amount=735,received_quantity=0)
        lot=self.lot(mid,'RM-20261128-007',day+' 09:00:00')
        self.document('PURCHASE_RECEIPT',po,self.rm,[(mid,lot,qty)],day+' 10:15:00','USB线来料待处置',blocked=True)
        for n,status in enumerate(['SUBMITTED','APPROVED']):
            po=self.insert('t_purchase_order',po_no=f'PO-20261127-0{n+5}',supplier_id=self.vendors[n],order_date='2026-11-27',expected_date='2026-12-02',total_amount=Decimal(str(self.price[2+n]))*500,status=status,remark='十二月滚动备料，尚未到货',created_by=self.buyer,created_at='2026-11-27 10:00:00')
            self.insert('t_purchase_order_item',po_id=po,material_id=2+n,quantity=500,unit_price=self.price[2+n],amount=Decimal(str(self.price[2+n]))*500,received_quantity=0)
        po=self.insert('t_purchase_order',po_no='PO-20261124-07',supplier_id=self.vendors[2],order_date='2026-11-24',expected_date='2026-12-01',total_amount=1050,status='PARTIAL_RECEIVED',remark='彩盒分两批交付，首批400个已收，余600个供应商排车中',created_by=self.buyer,created_at='2026-11-24 09:00:00',updated_at='2026-11-27 10:10:00')
        self.insert('t_purchase_order_item',po_id=po,material_id=13,quantity=1000,unit_price=1.05,amount=1050,received_quantity=400)
        lot=self.lot(13,'RM-20261127-013','2026-11-27 09:00:00')
        self.rawlots[13].append((lot,'2026-11-27'))
        self.document('PURCHASE_RECEIPT',po,self.rm,[(13,lot,400)],'2026-11-27 10:10:00','彩盒首批400个来料入库')

    def allocate(self, wh, mid, qty, time, wo=None):
        remain=Decimal(str(qty));result=[]
        for key in sorted(self.stock):
            w,loc,m,lot=key
            if w!=wh or m!=mid or self.stock[key]<=0:continue
            lotday=next((d for l,d in self.rawlots.get(m,[]) if l==lot),'1900-01-01')
            if lotday>time[:10]:continue
            if wo is not None and self.line[(wo,m,lot)]<=0:continue
            available=self.stock[key] if wo is None else min(self.stock[key],self.line[(wo,m,lot)])
            take=min(remain,available)
            if take>0:result.append((m,lot,take));remain-=take
            if remain==0:break
        assert remain==0,('shortage',mid,remain,time)
        return result

    def production(self):
        days=[];d=dt.date(2026,10,26)
        while len(days)<24:
            if d.weekday()!=6:days.append(d.isoformat())
            d+=dt.timedelta(days=1)
        specs=[(180,180,180),(210,200,200),(240,240,240),(180,160,160),(210,210,105),(240,220,0),(240,240,0),(180,180,0),(240,240,0),(120,120,0)]
        for b,(planned,ordered,shipped) in enumerate(specs):
            schedule=days[b*4:b*4+4] if b<6 else (['2026-11-23','2026-11-24','2026-11-25','2026-11-26'] if b==6 else ['2026-11-28','2026-11-30','2026-12-01','2026-12-02'])
            orderday=(dt.date.fromisoformat(schedule[0])-dt.timedelta(days=7)).isoformat() if b<8 else '2026-11-26'
            due=(dt.date.fromisoformat(schedule[-1])+dt.timedelta(days=3)).isoformat() if b<8 else '2026-12-08'
            price=Decimal(['42.80','43.50','41.60','44.20','42.50','41.80'][b%6]);customer=(b%6)
            no=f'SO-{orderday.replace("-","")}-{b+1:03}'
            sale=self.insert('t_sales_order',so_no=no,customer_id=self.customers[customer],order_date=orderday,delivery_date=due,total_amount=ordered*price,status='DRAFT' if b==9 else 'CONFIRMED',remark='A100黑色有线办公鼠标，60只/箱；分批交付' if b==4 else 'USB有线，1200DPI，按封样交货',created_by=self.sales,created_at=orderday+' 09:00:00',updated_at=orderday+' 09:00:00')
            self.insert('t_sales_order_item',so_id=sale,product_id=6,quantity=ordered,unit_price=price,amount=ordered*price)
            oid=self.insert('t_order',order_no=no,customer_name=['杭州云栖办公设备有限公司','南京禾序信息科技有限公司','合肥远澄商贸有限公司','成都启衡数码有限公司','武汉知行办公用品有限公司','苏州简川电子商务有限公司'][customer],product_name='A100有线办公鼠标',quantity=ordered,unit_price=price,total_amount=ordered*price,order_date=orderday,delivery_date=due,order_status=3 if shipped==ordered else 2 if b<8 else 0 if b==9 else 1,priority=2,remark='按客户交期安排生产；余量留作售后周转' if planned>ordered else '按合同批次交付',create_by=self.sales,create_time=orderday+' 09:00:00',update_time=orderday+' 09:00:00')
            summary=dict(order_no=no,order_id=oid,sales_id=sale,quantity=ordered,planned=planned,shipped=shipped)
            self.report['orders'].append(summary)
            if b==9:continue
            complete=planned if b<6 else 0
            pid=self.insert('t_production_plan',plan_no=f'PL-{schedule[0].replace("-","")}-{b+1:03}',order_id=oid,product_id=6,product_name='A100有线办公鼠标',plan_quantity=planned,completed_quantity=complete,start_date=schedule[0] if b<8 else '2026-12-03',end_date=schedule[-1] if b<8 else '2026-12-07',plan_status=2 if b<6 else 1 if b<8 else 0,priority=2,create_by=self.manager,create_time=orderday+' 14:00:00',update_time=orderday+' 14:00:00')
            if b==8:continue
            self.emit(f'UPDATE t_production_plan SET update_time={quote((schedule[-1] if b<6 else schedule[2] if b==6 else schedule[0])+" 17:50:00")} WHERE id={pid}')
            wcode=f'MO-{schedule[0].replace("-","")}-{b+1:03}'
            wo=self.insert('mm_work_order',code=wcode,plan_id=pid,bom_id=1,route_id=1,quantity=planned,bom_snapshot=self.bom,route_snapshot=self.ops,status='PRODUCTION_COMPLETED' if b<6 else 'IN_PROGRESS',created_by=self.manager,created_at=schedule[0]+' 07:40:00')
            summary['work_order']=wo
            self.emit(f'INSERT INTO mm_work_product(work_order_id,material_id,quantity) VALUES({wo},16,{planned})')
            for mid,per in self.raw.items():
                m=self.materials[mid]
                self.insert('mm_work_material',work_order_id=wo,material_id=mid,material_code=m['material_code'],material_name=m['material_name'],unit=m['unit'],required_quantity=per*planned)
            for j,op in enumerate(self.ops):
                self.insert('mm_work_output',work_order_id=wo,operation_id=op['id'],material_id=self.outputs[j],is_key=op['is_key'])
                for mid,per in self.consume[j].items():self.insert('mm_work_consumption',work_order_id=wo,operation_id=op['id'],material_id=mid,quantity_per_unit=per)
            time=schedule[0]+' 07:50:00';issue=[]
            for mid,per in self.raw.items():issue+=self.allocate(self.rm,mid,per*planned,time)
            self.document('LINE_ISSUE',wo,self.rm,issue,time,wcode+' 成套领料')
            # One recorded short return and reissue after label version confirmation.
            if b==3:
                mid=12;lot=next(l for m,l,q in issue if m==mid)
                self.document('LINE_RETURN',wo,self.rm,[(mid,lot,10)],schedule[0]+' 08:05:00','铭牌版本复核，未使用物料退回原批次')
                self.document('LINE_ISSUE',wo,self.rm,[(mid,lot,10)],schedule[0]+' 08:20:00','版本核对无误，按原批次补领铭牌')
            previous=None
            for j,op in enumerate(self.ops):
                day=schedule[j];start=day+' 08:00:00'
                amount=planned if b<6 or b==6 and j<2 else planned//2 if b==6 and j==2 or b==7 and j==0 else 0
                released=amount==planned
                end=day+' 18:00:00'
                tid=self.insert('t_production_task',task_no=f'TK-{schedule[0].replace("-","")}-{b+1:03}-{j+1}',plan_id=pid,task_type=j+1,product_id=6,product_name='A100有线办公鼠标',quantity=planned,assigned_user_id=self.worker,assigned_user_name=self.people[3]['real_name'],task_status=4 if released else 2 if amount else 0,start_time=start if amount else None,end_time=day+' 17:50:00' if released else None,remark=op['name'],create_time=schedule[0]+' 07:45:00',update_time=start if amount else schedule[0]+' 07:45:00')
                schedule_id=None
                if amount:
                    schedule_id=self.insert('mm_schedule',team_id=self.team,shift_id=self.shift,station_id=op['station_id'],equipment_id=1 if j==2 else None,start_at=start,end_at=end,created_at=schedule[0]+' 07:45:00')
                self.insert('mm_task_context',task_id=tid,work_order_id=wo,operation_id=op['id'],sequence_no=op['sequence_no'],predecessor_id=op['predecessor_id'],requires_qc=1,is_terminal=int(j==3),station_id=op['station_id'],schedule_id=schedule_id)
                if amount:
                    self.insert('mm_task_slot',task_id=tid,station_id=op['station_id'],owner_id=self.worker,start_at=start,end_at=end,quantity=planned)
                    reporttime=day+' 17:00:00'
                    rid=self.insert('t_production_report',task_id=tid,report_user_id=self.worker,report_user_name=self.people[3]['real_name'],report_quantity=amount,qualified_quantity=amount,defect_quantity=0,report_time=reporttime,remark='工序自检后报工；最终放行以质检记录为准')
                    self.insert('t_production_report_item',report_id=rid,product_id=6,good_quantity=amount,defective_quantity=0)
                    self.insert('mm_report_sheet',code=f'RP-{day.replace("-","")}-{b+1:03}-{j+1}',task_id=tid,reporter_id=self.worker,good_quantity=amount,bad_quantity=0,report_time=reporttime,remark='按当班实际完成量报工',created_by=self.worker,status='CONFIRMED',approved_by=self.manager,report_id=rid,approved_at=day+' 17:05:00')
                    for mid,per in self.consume[j].items():
                        for m,l,q in self.allocate(self.wip,mid,amount*per,reporttime,wo):self.line_move(wo,m,l,-q,'CONSUME',rid,reporttime)
                    outmid=self.outputs[j];lot=self.lot(outmid,('FG-MO-'+str(wo)) if j==3 else f'WIP-MO-{wo}-{outmid}',reporttime)
                    self.line_move(wo,outmid,lot,amount,'OUTPUT',rid,reporttime)
                    if released:
                        # Imperfect first-pass results followed by documented adjustment/reinspection.
                        defects=(2+b%3) if j==2 and b in [1,3,5] else 0
                        if defects:
                            iid=self.inspection(tid,amount,amount-defects,day+' 17:10:00',self.optemplates[j],True)
                            nc=self.insert('mm_nc',inspection_id=iid,task_id=tid,quantity=defects,status='CLOSED',decision='REWORK',reason='滚轮轴安装偏位，调整压装位置后逐台复测，不更换物料',approved_by=self.manager,created_at=day+' 17:15:00')
                            self.insert('mm_rework',nc_id=nc,task_id=tid,status='DONE',result='重新定位滚轮轴及线束，逐台复测点击、滚轮与USB功能合格',completed_by=self.worker,completed_at=day+' 17:35:00')
                        iid=self.inspection(tid,amount,amount,day+' 17:45:00',self.optemplates[j])
                        self.insert('mm_qc_todo',task_id=tid,work_order_id=wo,status='DONE',inspection_id=iid,created_at=day+' 17:05:00',completed_at=day+' 17:45:00')
                previous=tid
            if b<6:
                lot=self.lots[(16,'FG-MO-'+str(wo))]
                self.document('PRODUCTION_RECEIPT',wo,self.fg,[(16,lot,planned)],schedule[-1]+' 17:55:00',wcode+' 包装终检合格入库')
                if shipped:
                    shipday=(dt.date.fromisoformat(schedule[-1])+dt.timedelta(days=1)).isoformat()
                    self.document('SALES_SHIPMENT',oid,self.fg,[(16,lot,shipped)],shipday+' 10:30:00',no+' 客户订单交付')
                    self.emit(f'UPDATE t_order SET update_time={quote(shipday+" 10:30:00")} WHERE id={oid}')

    def inspection(self, task, qty, good, time, template, fail=False):
        iid=self.insert('mm_inspection',code=f'IPQC-{time[:10].replace("-","")}-{self.counts["mm_inspection"]+1:04}',template_id=template,kind='PROCESS',source_type='TASK',source_id=task,quantity=qty,qualified_quantity=good,results=self.results(template,'滚轮干涉，需调整装配位置' if fail else '外观、装配间隙与功能复测符合工艺标准',fail),status='BLOCKED' if fail else 'RELEASED',actor_id=self.qc,created_at=time)
        self.insert('t_quality_check',check_no=f'QC-{time[:10].replace("-","")}-{iid:04}',task_id=task,product_id=6,product_name='A100有线办公鼠标',check_quantity=qty,qualified_quantity=good,defect_quantity=qty-good,qualified_rate=round(good*100/qty,2),check_result=0 if fail else 1,checker_id=self.qc,checker_name=self.people[4]['real_name'],check_date=time,defect_desc='滚轮干涉' if fail else None,handle_result='返工后复检' if fail else '检验放行',create_time=time)
        return iid

    def finalize(self):
        for (wh,loc,mid,lot),q in self.stock.items():
            self.insert('t_inventory',warehouse_id=wh,location_id=loc,material_id=mid,lot_id=lot,quantity=q,last_update_time=self.last_move[(wh,loc,mid,lot)])
        for (wo,mid,lot),q in self.line.items():
            self.insert('mm_line_stock',work_order_id=wo,material_id=mid,lot_id=lot,quantity=q)
        self.emit('UPDATE t_material m SET current_stock=(SELECT COALESCE(SUM(i.quantity),0) FROM t_inventory i WHERE i.material_id=m.id AND i.is_deleted=0)')
        self.emit("UPDATE t_material SET current_stock=0 WHERE material_code='MAT-001'")
        self.report['table_inserts']=dict(self.counts)
        self.report['finished_goods_balance']=sum(q for (w,l,m,b),q in self.stock.items() if w==self.fg and m==16)
        self.checks = {
            'negative_inventory': 'SELECT COUNT(*) FROM t_inventory WHERE quantity<0 AND is_deleted=0',
            'inventory_vs_ledger': '''SELECT COUNT(*) FROM (SELECT i.warehouse_id,i.location_id,i.material_id,i.lot_id,SUM(i.quantity) q,(SELECT COALESCE(SUM(IF(t.transaction_type='IN',t.quantity,-t.quantity)),0) FROM t_inventory_transaction t WHERE t.warehouse_id=i.warehouse_id AND t.location_id<=>i.location_id AND t.material_id=i.material_id AND t.lot_id<=>i.lot_id) ledger FROM t_inventory i WHERE i.is_deleted=0 GROUP BY i.warehouse_id,i.location_id,i.material_id,i.lot_id HAVING q<>ledger)x''',
            'ledger_arithmetic': "SELECT COUNT(*) FROM t_inventory_transaction WHERE after_quantity<>before_quantity+IF(transaction_type='IN',quantity,-quantity) OR after_quantity<0",
            'line_vs_movement': '''SELECT COUNT(*) FROM mm_line_stock s WHERE s.quantity<>(SELECT COALESCE(SUM(m.quantity),0) FROM mm_line_movement m WHERE m.work_order_id=s.work_order_id AND m.material_id=s.material_id AND m.lot_id=s.lot_id)''',
            'line_vs_warehouse': f'''SELECT COUNT(*) FROM (SELECT s.material_id,s.lot_id,SUM(s.quantity) q,(SELECT COALESCE(SUM(i.quantity),0) FROM t_inventory i WHERE i.warehouse_id={self.wip} AND i.material_id=s.material_id AND i.lot_id=s.lot_id AND i.is_deleted=0) stock FROM mm_line_stock s GROUP BY s.material_id,s.lot_id HAVING q<>stock)x''',
            'sales_amount': "SELECT COUNT(*) FROM t_sales_order s WHERE s.so_no LIKE 'SO-%' AND s.total_amount<>(SELECT SUM(i.amount) FROM t_sales_order_item i WHERE i.so_id=s.id)",
            'purchase_amount': "SELECT COUNT(*) FROM t_purchase_order p WHERE p.po_no LIKE 'PO-%' AND p.total_amount<>(SELECT SUM(i.amount) FROM t_purchase_order_item i WHERE i.po_id=p.id)",
            'over_delivery': "SELECT COUNT(*) FROM t_order o WHERE (SELECT COALESCE(SUM(l.quantity),0) FROM mm_document d JOIN mm_document_line l ON l.document_id=d.id WHERE d.source_id=o.id AND d.kind='SALES_SHIPMENT' AND d.status='POSTED')>o.quantity",
            'purchase_received': "SELECT COUNT(*) FROM t_purchase_order_item i WHERE i.received_quantity<>(SELECT COALESCE(SUM(l.quantity),0) FROM mm_document d JOIN mm_document_line l ON l.document_id=d.id WHERE d.source_id=i.po_id AND d.kind='PURCHASE_RECEIPT' AND d.status='POSTED' AND l.material_id=i.material_id)",
            'unreleased_stock_documents': "SELECT COUNT(*) FROM mm_document_line l JOIN mm_document d ON d.id=l.document_id WHERE d.status='POSTED' AND d.kind IN('PURCHASE_RECEIPT','SALES_SHIPMENT') AND NOT EXISTS(SELECT 1 FROM mm_document_check c WHERE c.line_id=l.id AND c.status='RELEASED')",
            'orphan_stock_lines': "SELECT COUNT(*) FROM mm_document_line l LEFT JOIN mm_document d ON d.id=l.document_id LEFT JOIN t_lot b ON b.id=l.lot_id WHERE d.id IS NULL OR b.id IS NULL OR b.material_id<>l.material_id",
            'wrong_material_totals': 'SELECT COUNT(*) FROM t_material m WHERE m.current_stock<>(SELECT COALESCE(SUM(i.quantity),0) FROM t_inventory i WHERE i.material_id=m.id AND i.is_deleted=0)',
            'report_vs_task_quantity': 'SELECT COUNT(*) FROM t_production_task t WHERE (SELECT COALESCE(SUM(r.report_quantity),0) FROM t_production_report r WHERE r.task_id=t.id)>t.quantity',
            'completed_plan_vs_terminal_report': "SELECT COUNT(*) FROM t_production_plan p WHERE p.plan_no LIKE 'PL-%' AND p.completed_quantity<>(SELECT COALESCE(SUM(r.qualified_quantity),0) FROM t_production_report r JOIN mm_task_context c ON c.task_id=r.task_id JOIN mm_work_order w ON w.id=c.work_order_id WHERE w.plan_id=p.id AND c.is_terminal=1)",
            'work_material_vs_consumption_snapshot': '''SELECT COUNT(*) FROM mm_work_material m JOIN mm_work_order w ON w.id=m.work_order_id WHERE m.required_quantity<>(SELECT COALESCE(SUM(c.quantity_per_unit*w.quantity),0) FROM mm_work_consumption c WHERE c.work_order_id=w.id AND c.material_id=m.material_id)''',
            'ledger_chronological_balance': "SELECT COUNT(*) FROM (SELECT before_quantity,after_quantity,LAG(after_quantity,1,0) OVER(PARTITION BY warehouse_id,location_id,material_id,lot_id ORDER BY created_at,id) previous FROM t_inventory_transaction)x WHERE before_quantity<>previous",
            'future_actual_movements': 'SELECT COUNT(*) FROM t_inventory_transaction WHERE created_at>NOW()',
            'posted_header_vs_lines': "SELECT COUNT(*) FROM t_stock_in h WHERE h.total_quantity<>(SELECT COALESCE(SUM(i.quantity),0) FROM t_stock_in_item i WHERE i.stock_in_id=h.id)",
            'outbound_header_vs_lines': "SELECT COUNT(*) FROM t_stock_out h WHERE h.total_quantity<>(SELECT COALESCE(SUM(i.quantity),0) FROM t_stock_out_item i WHERE i.stock_out_id=h.id)",
            'missing_predecessor_operation': 'SELECT COUNT(*) FROM mm_task_context c WHERE c.predecessor_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM mm_task_context p WHERE p.work_order_id=c.work_order_id AND p.operation_id=c.predecessor_id)',
            'operator_overlapping_slots': 'SELECT COUNT(*) FROM mm_task_slot a JOIN mm_task_slot b ON a.id<b.id AND a.owner_id=b.owner_id AND a.start_at<b.end_at AND a.end_at>b.start_at',
            'quality_sample_totals': 'SELECT COUNT(*) FROM t_qc_inspection h WHERE h.is_deleted=0 AND h.sample_quantity<>(SELECT COALESCE(SUM(i.sample_quantity),0) FROM t_qc_inspection_item i WHERE i.inspection_id=h.id)',
            'quality_quantity_arithmetic': 'SELECT COUNT(*) FROM t_qc_inspection WHERE sample_quantity<>qualified_quantity+defective_quantity OR qualified_quantity>sample_quantity',
        }
        for name,q in self.checks.items():
            self.emit('INSERT INTO import_assertion '+q)
        self.emit(f"INSERT INTO mm_audit(actor_id,resource,action,record_id) VALUES({self.actor},'business-data-import',{quote(RUN)},0)")
        self.emit('COMMIT')


def main():
    sys.stdout.reconfigure(encoding='utf8')
    p=argparse.ArgumentParser();p.add_argument('--database',required=True);p.add_argument('--apply',action='store_true');a=p.parse_args()
    assert os.environ.get('MYSQL_PWD'), 'Provide MYSQL_PWD in the process environment only'
    assert a.database in ('mouse_mes_restore','mouse_mes_seed_check_20261129'), 'Unreviewed database target'
    out=ROOT/'.runtime/business-data';out.mkdir(parents=True,exist_ok=True)
    if sql(f"SELECT COUNT(*) FROM mm_audit WHERE resource='business-data-import' AND action={quote(RUN)}",a.database)!='0':
        print('Already imported; no duplicate writes');return
    job=Import(a.database);job.cleanup();job.masters();job.supply();job.production();job.finalize()
    script='\n'.join(job.commands)+'\n';(out/'import.sql').write_text(script,encoding='utf8')
    if a.apply:
        backup=out/('pre_import_'+dt.datetime.now().strftime('%Y%m%d_%H%M%S')+'.sql')
        with backup.open('wb') as f:
            r=subprocess.run([str(MYSQL.with_name('mysqldump.exe')),'-h','127.0.0.1','-u','root','--single-transaction','--routines','--triggers','--default-character-set=utf8mb4',a.database],stdout=f,stderr=subprocess.PIPE)
        assert r.returncode==0 and backup.stat().st_size>1000,'Full backup failed; import aborted'
        job.report['backup']=str(backup)
        result=sql(script,a.database)
        job.report['checks']={k:int(sql(q,a.database)) for k,q in job.checks.items()}
        assert not any(job.report['checks'].values())
        print('Committed; reconciliation passed')
    else:print('Prepared only; no database writes')
    (out/'report.json').write_text(json.dumps(job.report,ensure_ascii=False,indent=2,default=str),encoding='utf8')
    print(json.dumps(job.report,ensure_ascii=False,default=str))


if __name__=='__main__':main()
