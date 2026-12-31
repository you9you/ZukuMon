# ZukuMon

用 [Shizuku](https://shizuku.rikka.app/) / [Sui](https://github.com/topjohnwu/Sui) 权限查看设备上**所有进程**的 CPU / 内存占用，一个轻量的手机任务管理器（top 的图形化）。

<p align="center">
  <img src="docs/preview-list.jpg" width="270" alt="进程列表" />
  <img src="docs/preview-detail.jpg" width="270" alt="进程详情" />
</p>

## 功能

- **全量进程**：包括系统进程和内核线程，普通 App 因 hidepid 看不到的都能列出
- **实时 CPU%**：`/proc/stat` 两帧差值计算，单核 100% 满格制，2 秒自动刷新
- **内存**：RSS 列表直显；详情页 PSS/RSS（smaps_rollup）、FD 数、线程、启动时间、完整 cmdline
- **应用视图**：默认只显示 App（含 systemui 等系统 UID 的应用，带图标和中文名），可切「系统 / 全部」
- **排序搜索**：CPU / 内存 / PID / 名称排序（并列按内存消序），按名称 / 包名 / PID 搜索
- **杀进程**：详情页 SIGTERM / SIGKILL，二次确认
- **顺手的细节**：滚动中冻结数据、松手刷新；预测式返回手势；首帧自动补采，启动即见真实 CPU

## 使用条件

任选其一，App 自身不申请 root：

| 通道 | 说明 |
|---|---|
| **Sui**（Magisk/Zygisk + root） | 推荐，全自动，服务进程以 root 运行 |
| **Shizuku** | 需安装 Shizuku 并按其文档激活（无线调试或 root） |

数据采集全部经 Shizuku UserService（shell/root 身份）直读 `/proc`，App 主进程不调用任何隐藏系统 API。

## 构建

```bash
./gradlew assembleDebug        # 产物 app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # 解析层单元测试
```

minSdk 31（Android 12+）。调试日志：`adb logcat -s ZukuMon`。

## FAQ

- **为什么必须 Shizuku/Sui？** 非 root 应用只能看到自己的进程，这是内核 hidepid 的限制，没有绕过手段。
- **杀进程失败？** 依赖通道身份（root 可行；shell 对部分系统进程无效），属预期行为。
- **CPU 数值和 Shizuku 里的 top 对不上？** 本应用按单核满格（多核可 >100%）统计，top 默认按单核平均，口径不同。
