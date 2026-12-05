plugins {
    id("net.fabricmc.fabric-loom") version "1.19-SNAPSHOT" apply false
}

// version は gradle.properties の VersionPlaceholder を CI がリリース / コミットのバージョンに置き換える
allprojects {
    group = "party.morino"
}
