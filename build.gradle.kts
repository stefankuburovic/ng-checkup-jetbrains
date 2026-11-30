import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.2.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.stefankuburovic"
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // -PlocalIde=/Applications/WebStorm.app builds against an installed IDE instead of downloading one.
        val localIde = providers.gradleProperty("localIde").orNull
        if (localIde != null) local(localIde) else webstorm(providers.gradleProperty("platformVersion"))
        bundledPlugin("JavaScript")
    }
}

// The 2025.1 platform runs on Java 21; any JDK from 21 on builds for it.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}
tasks.withType<JavaCompile>().configureEach { options.release.set(21) }
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        // Real JVM default methods, no compatibility bridges: the bridges re-declare platform methods marked internal or deprecated (getIcon, isApplicable), which the Marketplace verifier reports as our own use of them.
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
        freeCompilerArgs.add("-Xjdk-release=21")
        // The Kotlin standard library is the one the IDE bundles, so the code is compiled against its API.
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
    }
}

intellijPlatform {
    buildSearchableOptions = false
    // ./gradlew verifyPlugin: the Marketplace's own compatibility check, against the IDE given with -PverifyIde (an installed one), else the newest WebStorm release.
    pluginVerification {
        ides {
            val verifyIde = providers.gradleProperty("verifyIde").orNull
            if (verifyIde != null) local(file(verifyIde)) else recommended()
        }
    }
    pluginConfiguration {
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("sinceBuild")
            untilBuild = provider { null }
        }
    }
}

// The Node side: ng-checkup bundled into worker/dist, shipped next to the plugin jar in <plugin>/worker.
val buildWorker by tasks.registering(Exec::class) {
    workingDir = file("worker")
    commandLine("sh", "-c", "npm ci && npm run build:production")
    inputs.dir("worker/src")
    inputs.files("worker/package.json", "worker/package-lock.json", "worker/esbuild.mjs")
    outputs.dir("worker/dist")
}

// Every sandbox: the one buildPlugin zips, and the ones runIde and the tests start from.
tasks.withType<org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask>().configureEach {
    dependsOn(buildWorker)
    from("worker/dist") {
        into(intellijPlatform.projectName.map { "$it/worker" })
    }
}
