// Deer Client: un'unica codebase per Windows, macOS e Linux.
rootProject.name = "deer-client"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include(
    "core",
    "platform:platform-api",
    "platform:platform-common",
    "platform:platform-windows",
    "platform:platform-macos",
    "platform:platform-linux",
    "sql-parser",
    "sql-tools",
    "database-api",
    "driver-manager",
    "database-engine",
    "data-transfer",
    "analysis",
    "drivers:sqlite",
    "drivers:postgresql",
    "drivers:oracle",
    "drivers:h2",
    "drivers:duckdb",
    "drivers:mysql",
    "drivers:sqlserver",
    "drivers:generic",
    "drivers:clickhouse",
    "drivers:trino",
    "drivers:snowflake",
    "drivers:live-tests",
    "drivers:mongodb",
    "drivers:redis",
    "connection-manager",
    "query-history",
    "updater",
    "ai-assistant",
    "simulation",
    "app-desktop",
)
