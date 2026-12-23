plugins {
    java
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // 稼働中の 4.2.1 でも動く (使っている API は 4.2.0 から変わらず、コンパイル結果も同じ)
    compileOnly("com.velocitypowered:velocity-api:4.4.1")
    testImplementation("com.velocitypowered:velocity-api:4.4.1")
    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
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
