// パソコンで解析部分だけを確かめるための単独ビルド（gradle -p core test）。アプリは app/build.gradle.kts からこのソースを使う
pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "datagura-core"
