# 算法算力 · 双端版

把算力跑分拆成**两个独立 APK**：客户端负责自定义参数、下发指令、展示结果；运行端负责监听、执行算法、把结果回传。界面与交互参照「算力跑分平台」风格：深色大标题、实时 CPU 占用、参数滑块、按钮矩阵、日志与结果面板。

| APK | 应用名 | 作用 |
|---|---|---|
| `client` | 算法算力 · 控制台 | 调参、发指令、收结果 |
| `runner` | 算法算力 · 运行端 | 监听端口、跑算法、回传 |

## 通信方式

三种通道共用同一套**行式 JSON over UTF-8** 协议：

1. **TCP 直连**（主通道）：运行端监听 `0.0.0.0:<自定义端口>`，默认 `8080`
   - 同机双开：客户端填 `127.0.0.1`
   - 同一 WiFi / 热点：填运行端局域网 IP，或点「局域网发现」用 UDP `18080` 广播自动搜到
   - **内网穿透**：把运行端端口映射出去，客户端直接填公网域名/IP + 映射端口即可，无需另建中转服务器
2. **公网服务器**：把运行端部署在公网可达的机器/端口上，客户端填公网地址，走同一 TCP 协议
3. **蓝牙 RFCOMM**：运行端点「蓝牙监听：开」，客户端「蓝牙设备」选已配对设备连接（Android 12+ 需授权 `BLUETOOTH_CONNECT`）

端口可在两端任意自定义（1–65535），只要一致即可。

## 协议

```
C→R  {"type":"ping"}
C→R  {"type":"task","id":"...","task":"alu","params":{...}}
R→C  {"type":"pong","device":"...","port":8080,"bluetooth":false}
R→C  {"type":"ack","id":"...","task":"alu"}
R→C  {"type":"log","id":"...","text":"..."}       // 实时进度
R→C  {"type":"result","ok":true,"score":...,"elapsedMs":...,"throughput":...,"items":[...]}
R→C  {"type":"error","message":"..."}
```

任务队列串行执行，避免多客户端并发跑分互相干扰；每个连接独立线程，日志实时流式回传。

## 算法与可调参数（全部由客户端下发）

**图一六项**：素数-单线程（埃氏筛）、素数-4线程（分段试除并行）、蒙特卡洛π（LCG 采样）、原生矩阵乘法（双精度三重循环）、快速排序（手写原地快排）、手写 FFT（迭代 Cooley-Tukey）

**扩展内核**：SHA-256 摘要吞吐、缓存/分支访存、整数 ALU、二分查找

**组合任务**：`自定义组合`（内核 ID 任意排列串联）、`一键全套`（全部内核 + 几何平均综合分）

**滑块参数**：素数上限、蒙特卡洛采样、矩阵尺寸、排序数组长度、FFT 采样点数、扩展迭代次数、并行线程数、重复次数；另有自定义内核串、备注文本。运行端不写死任何算力规模，完全按指令执行。

结果含综合分、排名、耗时、吞吐量（MOPS / MB/s）、折算操作数、各分项明细、校验和、设备信息；蒙特卡洛额外回算 π 近似值。

## 构建

```bash
./gradlew :client:assembleDebug :runner:assembleDebug
```

产物：
- `client/build/outputs/apk/debug/client-debug.apk`
- `runner/build/outputs/apk/debug/runner-debug.apk`

GitHub Actions 会在推送到 `main` 后自动编译两个 APK，回写到 `apk/` 目录并上传为 artifact，可直接下载安装。

## 工程结构

```
shared/src/main/java/com/lyu323/algocompute/shared/   两端共用源码（Gradle sourceSets 引入）
├── Protocol.java    协议、任务字典、默认参数
├── Link.java        TCP / 蓝牙统一行协议通道
├── Discovery.java   UDP 广播发现
├── Bench.java       全部算法内核与并行调度
├── SysInfo.java     /proc、/sys 只读采样
└── Ui.java          暗色 UI 工具
client/   客户端模块（零第三方依赖）
runner/   运行端模块 + 前台服务 RunnerService
```

技术栈：Java 17 语法 / Android minSdk 21 / compileSdk 34 / AGP 8.4.0 / Gradle 8.6，**零第三方库**（JSON 用框架自带 `org.json`）。无需联网权限以外的敏感权限，不挖矿、不采集用户数据。

## 使用流程

1. 两台手机（或同一台手机装两个 APK）分别安装
2. 运行端：填端口 → 「启动监听」；如需蓝牙再开「蓝牙监听」
3. 客户端：填地址与端口 → 「连接」（或「局域网发现」/「蓝牙设备」）
4. 拖动滑块自定义算力规模，点任意任务按钮，结果实时回传并显示

## License

MIT
