# MouseMES日常业务库主从复制与读写分离：人工验收

## 唯一业务环境

日常数据库名mouse_mes_restore。3306为现有主节点（server_id=1），3307为本机从节点（server_id=3307），两节点保存同名业务库，通过binlog文件/位置持续复制。不是两套独立业务。

前端http://127.0.0.1:5173/login；Java后端8080。原负载均衡部署仍处于退役状态，本次未启动8090/8087/8088。没有重新创建acceptance或rw_lab业务库。

## 启动

- 脚本启动：根目录启动MouseMES.cmd，已接入08-environment/Start-MouseMES-ReadWrite.ps1。脚本先启动/检查从库，再启动日常后端和前端。3306及Redis沿用本机配置。
- IDEA启动：已为MouseMesApplication运行配置添加MES_READWRITE_ENABLED、USERNAME、PASSWORD、PRIMARY_URL、REPLICA_URL环境变量。先运行08-environment/Start-MySQL-Replica.ps1，再启动IDEA后端和前端。IDEA如仍显示旧配置，应重新打开运行配置核对，不要把含密码的环境变量截图发出。
- 原01-backend/config/application.properties未被改写；主从凭据保存在被Git忽略的.runtime/mysql-replication/state.json和本机IDEA运行配置中。
- 3307复用已存在的独立MySQL数据目录.runtime/readwrite/data；其实际启动配置现为.runtime/mysql-replication/replica.ini，旧实验启动脚本仍停用。
- 临时SQL快照导入后已删除，不保留数据库备份。当前验收启动进程暂时关闭业务定时任务，以免自动推进历史业务；此设置没有写入IDEA。

## 第一步：Navicat建立两个连接

主库连接127.0.0.1:3306，选择mouse_mes_restore；从库连接127.0.0.1:3307，选择同名库。从库普通查询账号mes_app，密码为本机state.json的appPassword；复制状态检查使用从库root及该文件replicaRootPassword。不要把密码展示在演示画面。

两边分别运行：
```sql
SELECT @@port AS port, @@server_id AS server_id, @@read_only AS read_only,
       @@super_read_only AS super_read_only, DATABASE() AS database_name;
```
预期主节点3306/1，从节点3307/3307；从节点两个只读值均为1，库名均为mouse_mes_restore。

## 第二步：复制线程

从库root窗口执行SHOW REPLICA STATUS;。确认Source_Port=3306，Replica_IO_Running和Replica_SQL_Running均Yes，Last_IO_Error和Last_SQL_Error为空，过滤项为mouse_mes_restore.%。Seconds_Behind_Source=0只是当时状态，不承诺始终零延迟。

## 第三步：打开真实路由日志

脚本启动的服务在项目根目录PowerShell执行：
```powershell
Get-Content .runtime/logs/backend.stdout.log -Tail 0 -Wait | Select-String ReadWriteEvidence
```
IDEA启动看IDEA控制台，也可看01-backend/logs/mouse-mes.log。每次获取连接会查询实际@@server_id、@@port、CONNECTION_ID和DATABASE；不是仅打印预设primary/replica标签。

## 第四步：新增专用订单

页面登录后进入订单列表，新建MANUAL-RW-当前时间，客户及备注明确写人工验收，数量2、单价10、金额20。只保存，不制定计划、不领料、不发货。确认新增请求POST日志port=3306。

主从各运行（替换实际订单号）：
```sql
SELECT id,order_no,quantity,total_amount,remark,deleted
FROM mouse_mes_restore.t_order WHERE order_no='MANUAL-RW-实际时间';
```
两边最终都有相同记录，证明主库新增复制到从库。普通查询可能稍有延迟，重新执行查询，不要手工往从库补数据。

## 第五步：应用读从库

刷新订单列表或打开详情，确认GET业务查询的日志port=3307。只看到数据库里存在相同记录不能证明读写分离，必须核对应用实际连接。

如果页面详情复用了列表中的数据而未发请求，使用浏览器Network检查；也可用下述PowerShell明确请求接口。

```powershell
$base='http://127.0.0.1:8080/api'
$credential=Get-Credential -UserName '109001' -Message '输入MES密码'
$body=@{userCode=$credential.UserName;password=$credential.GetNetworkCredential().Password}|ConvertTo-Json
$login=Invoke-RestMethod -Uri "$base/auth/login" -Method Post -ContentType 'application/json' -Body $body
$login|Select-Object code,msg
$headers=@{Authorization="Bearer $($login.data.token)"}
$orderId=替换为整数订单ID
$detail=Invoke-RestMethod -Uri "$base/orders/$orderId" -Headers $headers
$detail.data|Select-Object id,orderNo,quantity,totalAmount,remark
```
不要打印完整login变量，其中含令牌。GET /api/orders/ID应实际连接3307。

## 第六步：修改与写后读取

页面把该订单数量修改为3、金额30、备注改为人工修改验收，保存刷新。PUT日志连接3306，主从SQL最终都显示新值；普通GET再连接3307。PUT请求及事务中的查询保留在主库，以避免读到修改前的值。

要求立即读最新值时可验证：
```powershell
$detail=Invoke-RestMethod -Uri "$base/orders/${orderId}?consistency=primary" -Headers $headers
$detail.data|Select-Object id,quantity,totalAmount
```
预期GET这次连接3306。这是明确的一致性选择，并非路由失效。

## 第七步：从库写保护

在从库mes_app连接中执行，仅针对自己的测试订单：
```sql
UPDATE mouse_mes_restore.t_order SET remark='不应成功' WHERE id=测试订单ID;
```
预期权限错误，备注不变。账号只有SELECT；从库super_read_only是另外一层保护。不要修改主库历史单据。

## 第八步：删除与核对

页面删除专用测试订单，或使用：
```powershell
Invoke-RestMethod -Uri "$base/orders/$orderId" -Method Delete -Headers $headers | Select-Object code,msg
```
DELETE连接3306；两边SQL查询最终deleted=1，为逻辑删除。测试编号及审计记录可保留，未推进其他业务。最后退出：
```powershell
Invoke-RestMethod -Uri "$base/auth/logout" -Method Post -Headers $headers -ContentType 'application/json' -Body '{}' | Select-Object code,msg
```

## 验收证据与结论边界

本次自动验证：22项接口及复制检查通过，测试订单已逻辑删除。真实结果见.runtime/mysql-replication/verification.json，连接证据routing-evidence.txt，复制状态replication-status.txt。7项路由单元测试通过；此前实验环境真实事务回滚测试不能冒称为本次业务库现场测试。本次验证了非法修改拒绝后数据不变，未在原业务库故意制造半提交故障。

普通SELECT可路由从库，写操作主库，事务及非GET请求固定主库；锁定SELECT、会话SQL、无法明确判定的SQL保守使用主库。未实现自动故障切换、跨机容灾、跨请求自动读己之写。路由取证会增加节点身份SQL开销。

## 答辩解说

“我们保留原业务数据库mouse_mes_restore，在另一个MySQL实例建立同名副本。主库通过binlog向从库复制，应用通过两个数据源将普通查询分配给从库，将写操作和事务保留在主库。现在通过订单新增、修改、删除证明复制，再通过实际连接查询到的节点身份，证明Java读写请求去了不同节点。两实例在同一电脑，未宣称具备机器级容灾。”
