plugins {
    id("net.fabricmc.fabric-loom")
}

base { archivesName = "mc-screenshot-mcp-fabric" }

repositories {
    maven("https://api.modrinth.com/maven") { content { includeGroup("maven.modrinth") } }
}

dependencies {
    minecraft("com.mojang:minecraft:26.3")
    implementation("net.fabricmc:fabric-loader:0.20.1")
    // Iris の内部 API (パック切り替え / reload) を直接呼ぶ。実行時は mods/ の Iris を使う
    compileOnly("maven.modrinth:iris:1.11.7+26.3-fabric")
}

java { toolchain.languageVersion = JavaLanguageVersion.of(25) }

tasks.processResources {
    val version = project.version
    inputs.property("version", version)
    filesMatching("fabric.mod.json") { expand("version" to version) }
}

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("maven.modrinth:iris:1.11.7+26.3-fabric")
}

tasks.test { useJUnitPlatform() }
