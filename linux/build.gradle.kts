plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

// Build for one CPU type at a time: gradle fatJar -Parch=x64   or   -Parch=arm64
val targetArch = (findProperty("arch") as String?) ?: "x64"

dependencies {
    implementation(if (targetArch == "arm64") compose.desktop.linux_arm64 else compose.desktop.linux_x64)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.eclipse.jgit:org.eclipse.jgit:5.13.3.202401111512-r")
    implementation("org.json:json:20240303")
    implementation("org.slf4j:slf4j-nop:1.7.36")
}

kotlin {
    jvmToolchain(17)
}

compose.desktop {
    application {
        mainClass = "com.zep245.gitdesk.MainKt"
    }
}

// One jar with everything inside. The AppImage script puts it next to a Java runtime.
tasks.register<Jar>("fatJar") {
    group = "build"
    archiveFileName.set("GitDesk-$targetArch.jar")
    manifest { attributes["Main-Class"] = "com.zep245.gitdesk.MainKt" }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/*.EC", "META-INF/versions/9/module-info.class")
}
