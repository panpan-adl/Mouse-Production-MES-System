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

日常照常启动 Java 后端，并在 02-frontend-web 执行 npm run dev。Vite 只读取人脸入口开关，不再启动 Python 服务。先运行根目录“启动人脸服务.cmd”，再启动 Java 与前端。模型加载后即可使用 localhost:5173/login。

## 验收

- 用密码登录，在个人设置的安全中心将面部对准白底头形扫描区。录入成功提示应在三秒后消失，刷新后应保留开通状态和最近录入时间。解绑后应显示未开通。
- 退出后直接点击人脸登录。识别成功应显示姓名与工号，三秒后进入对应岗位页面。
- 检查识别到的工号，测试异人、多人、照片、视频重放以及解除绑定后的拒绝。
- 检查推理服务不可用时密码登录可用。恢复推理服务后重新录入或登录。
- 记录成功率、误认、误拒、响应时间分位数、并发数和测试样本条件。首次模型权重下载单独计时。
- 人脸模板保存在验收库，验证完成后通过安全中心解绑。

## Windows 配置入口

在项目根目录双击“配置人脸环境.cmd”。需先安装 Python 3.13 64 位及 Python Launcher。脚本创建本仓库内的 .venv、安装并检查依赖、生成缺失的本机密钥，已有密钥会保留。网络下载失败后可重新执行。新数据库仍需先执行 04-database/face_login.sql。配置完成后重新启动 IDEA 后端和 VS Code 前端。阈值 0.80/0.10 为联调初始值，真人识别可靠性尚待校准。

## Enrollment quality and duplicate binding

Enrollment uses MediaPipe Face Landmarker 0.10.32 (Google float16 model v1), only as a registration quality gate. Login SFace extraction and template version are unchanged. Setup-Windows.ps1 downloads the versioned model and checks SHA-256. No additional PAD module is introduced.

Registration checks head yaw/pitch within 20 degrees, roll within 15 degrees, jawOpen <= 0.35 and rejects strong bilateral eye squint (>0.80). These are provisional guidance parameters, not calibrated biometric guarantees; test normal faces, exaggerated mouths, and head turns on the actual camera. Blendshape scores are coefficients, not probabilities. A rejected capture is not saved. Ordinary blinking and mild smiles are not explicitly blocked. Missing quality dependencies/model block registration, not password login or ordinary face login.

Before saving, Java compares the new vector against other accounts' templates of the same model and key (including disabled accounts). mes.face.enrollment-duplicate-threshold defaults to 0.75, independently of login threshold. This is a conservative suspected-duplicate review gate, not proof of identity. Own-account templates are excluded so updates remain possible. No identities or scores are exposed to the client. No old-version vectors are mixed; old templates cannot be checked until re-enrollment. Existing duplicate bindings are retained for administrator review. Enrollment operations are serialized in one Java instance; multi-instance deployment requires a shared enrollment lock before using this policy concurrently.

After this update restart the IDEA Java backend and the Python inference service, then refresh the existing frontend. Setup installation preserves local login thresholds. No database migration is required. Test: unbound account cannot open removal dialog; bound account uses in-app confirmation; natural registration succeeds; exaggerated mouth/head turn receives guidance; enrolling another account with the same face is paused and leaves both templates unchanged.

解绑弹窗内填写当前密码，错误提示保留在弹窗内；仅解绑成功才关闭。扫描线仅在采集阶段显示；预览保留并不代表正在采集，失败后需点击重新采集。录入状态接口包含 enrollmentChecks，推理响应包含 enrollmentChecked；缺失则不保存，防止旧服务绕过录入检查。Java与Python更新后均需重启。

共享登录策略：application.yml默认相似度门槛0.75、第一第二名分差0.10，随代码提交。Windows配置脚本不再生成这些参数的本机覆盖。环境变量MES_FACE_THRESHOLD、MES_FACE_MARGIN或已有本地mes.face.threshold、mes.face.margin仍可覆盖默认值；旧安装若保留0.80，需要显式调整或删除覆盖项才能采用共享默认值。密钥、数据库密码与模板数据不提交。圆形扫描区域、弹窗、扫描状态反馈均为前端源码，随版本发布。以上参数为当前项目策略，不代表已经完成跨人群阈值校准。

照片录入：员工在个人中心选择上传照片，与摄像头录入二选一，需本人当前密码；管理员（权限角色9）在用户管理列表选择照片录脸，输入管理员自己的当前密码。仅支持不超过5MB的JPG/PNG，浏览器等比例缩放至640x480后发送。独立/enroll-photo接口执行单人脸、质量、姿态表情检查和SFace提取，不执行静态照片活体检测；登录/infer仍强制活体。跨账号重复模板会阻止保存，旧模板版本不混排。保存加密特征，不保存原始照片；操作日志记录经办人、目标账号ID及时间，不记录照片或特征。照片属于谁无法仅凭账号密码证明。Java/Python需重启加载，无数据库迁移要求。

照片有效边界：浏览器不再预先补白，服务端按收到照片的实际尺寸生成边界，补白只用于固定尺寸推理。检查人脸框、五点及密集关键点的嘴唇/下巴/额头/两侧是否贴近或超出有效像素范围。此项仅为几何完整性筛查，预测关键点不证明实际可见，不具备独立捂嘴或遮挡检测能力。旧模板不自动重验。

## Fresh Windows checkout / local paths

Install Python 3.13 x64 with Python Launcher first. Run `启动人脸服务.cmd`: it checks imports, creates `09-face-inference/.venv` and installs dependencies when missing, prepares the landmark model, and starts the service. First setup requires network access and may take a long time. Failure must be resolved before face login is declared ready. Existing encryption keys are preserved.

Python is always project-local; no developer-user paths or python-path.txt are used. Model cache defaults to `%LOCALAPPDATA%/MouseMES/face-models`; override with `MES_FACE_MODELS_HOME`. Test non-ASCII model paths on the target computer; use an ASCII local override if OpenCV cannot load them. After moving the checkout, recreate the virtual environment instead of copying it.

This is a face-service bootstrap, not a complete fresh-machine MES installer: Java, Maven, Node, MySQL, Redis, database initialization and `08-environment/config.local.json` still require configuration. Face database schema must be prepared in the intended database. Do not run migrations against an unspecified database. Full readiness requires `/health` to report the expected ready/model version, Java connectivity, enrollment and login tests. Merely installing packages is insufficient.

## Java startup integration

When `mes.face.enabled=true`, Java checks `/health` and the expected model version at startup. On Windows, the default local endpoint (port 8091) can be started automatically with the project `.venv`. An existing healthy service is reused. Cooperating Java instances use a file lock; an occupied port is never forcibly replaced. Readiness waits up to 90 seconds, then warns while allowing password login and other business services to continue. Logs: `.runtime/face-local/java-face.stdout.log` and `java-face.stderr.log`. The Python helper remains alive across Java restarts.

Run `配置人脸环境.cmd` once on a new machine before starting Java. This preserves existing keys. No dependency installation is performed implicitly by Java. Set `mes.face.autostart.enabled=false` for externally managed services; use `mes.face.autostart.project-root` if the Java working directory is outside the checkout. `mes.face.autostart.timeout-seconds` is bounded to 1–300 seconds. This mechanism cannot compensate for invalid Spring configuration, missing database schema or an invalid template encryption key.
