pluginManagement { repositories { google(); maven("https://repo1.maven.org/maven2"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); maven("https://repo1.maven.org/maven2"); mavenCentral(); maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\..*") } } } }
rootProject.name = "EstragandoFaceburro"
include(":app")
