# JCLI Toolkit 协作

- 使用仓库 Gradle Wrapper 和 Java 17 兼容源码。命令分派和 Picocli 注册由 cli-entry 负责，公共接口放在 core，文件与生成逻辑分别放在 file-ops 和 codegen。新增命令同步更新帮助和示例。
- 保留 Main 作为进程出口。测试命令执行时断言返回码，避免在测试进程直接调用会退出 JVM 的 Main.main。插件通过 ServiceLoader 装载，打包后核对服务描述文件是否合并。
- 在根目录运行 `./gradlew lint` 统一检查所有模块的 Checkstyle 与 SpotBugs。Windows 使用 `.\gradlew.bat lint`。改动后运行受影响模块的测试，交付构建用 `./gradlew clean build shadowJar`。
- 保持模块现有覆盖率要求。用临时目录验证文件操作，避免读写用户实际的插件、模板和输出目录。
