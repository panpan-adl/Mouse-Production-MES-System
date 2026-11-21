# MES 人脸登录本机验收

人脸登录默认关闭。普通 MES 按原来的 Java、Node.js、MySQL 和 Redis 流程启动。

## 准备

1. 备份验收库，选择该库执行 04-database/face_login.sql。
2. 使用 Python 3.13 64 位创建本机虚拟环境，在 09-face-inference 下执行 pip install -r requirements.txt。
3. 为 Python 和 Spring Boot 设置同一个随机 MES_FACE_SECRET，至少 32 个字符。启动 app.py，默认监听 127.0.0.1:8091。
4. Spring Boot 设置 MES_FACE_ENABLED=true。MES_FACE_ENDPOINT 默认是 http://127.0.0.1:8091。
5. Spring Boot 设置 MES_FACE_KEY 为独立生成的 32 字节 Base64 密钥。重启时沿用同一个值，否则已有模板需要重新录入。密钥和本机配置留在仓库之外。
6. 显式设置 MES_FACE_THRESHOLD 和 MES_FACE_MARGIN。隔离联调可分别从 0.80 和 0.10 开始，真实样本校准后再决定验收值。
7. Windows 本机使用下方的自动启动配置。其他环境可设置 VITE_FACE_LOGIN=1 并单独部署推理服务。

## Windows 本机自动启动

首次配置时，在项目根目录安装推理依赖：

```powershell
py -3.13 -m venv 09-face-inference/.venv
.\09-face-inference\.venv\Scripts\python.exe -m pip install -r 09-face-inference/requirements.txt
```

在本机的 01-backend/config/application.properties 保存 mes.face.enabled=true、mes.face.secret、mes.face.key、mes.face.threshold、mes.face.margin。已有模板需沿用原密钥。该配置由 Git 忽略。

日常照常启动 Java 后端，并在 02-frontend-web 执行 npm run dev。Vite 读取本机的人脸开关，并在 8091 无服务时启动本仓库的推理脚本。模型加载后即可使用 localhost:5173/login。

## 验收

- 用密码登录，在个人设置的安全中心将面部对准白底头形扫描区。录入成功提示应在三秒后消失，刷新后应保留开通状态和最近录入时间。解绑后应显示未开通。
- 退出后直接点击人脸登录。识别成功应显示姓名与工号，三秒后进入对应岗位页面。
- 检查识别到的工号，测试异人、多人、照片、视频重放以及解除绑定后的拒绝。
- 检查推理服务不可用时密码登录可用。恢复推理服务后重新录入或登录。
- 记录成功率、误认、误拒、响应时间分位数、并发数和测试样本条件。首次模型权重下载单独计时。
- 人脸模板保存在验收库，验证完成后通过安全中心解绑。

## Windows 配置入口

在项目根目录双击“配置人脸环境.cmd”。需先安装 Python 3.13 64 位及 Python Launcher。脚本创建本仓库内的 .venv、安装并检查依赖、生成缺失的本机密钥，已有密钥会保留。网络下载失败后可重新执行。新数据库仍需先执行 04-database/face_login.sql。配置完成后重新启动 IDEA 后端和 VS Code 前端。阈值 0.80/0.10 为联调初始值，真人识别可靠性尚待校准。
