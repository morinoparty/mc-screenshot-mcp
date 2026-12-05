plugins {
    java
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // 4.2.1 は release が publish されていない。稼働中の 4.2.1 と API 互換
    compileOnly("com.velocitypowered:velocity-api:4.2.0")
    testImplementation("com.velocitypowered:velocity-api:4.2.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

base { archivesName = "mc-screenshot-mcp-velocity" }

java { toolchain.languageVersion = JavaLanguageVersion.of(25) }

tasks.test { useJUnitPlatform() }

tasks.processResources {
    val version = project.version
    inputs.property("version", version)
    filesMatching("velocity-plugin.json") { expand("version" to version) }
}
