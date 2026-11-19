import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("com.diffplug.spotless")
    id("net.ltgt.errorprone")
}

val libs = versionCatalogs.named("libs")

group = "io.github.technoflask.flowpay"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
        vendor = JvmVendorSpec.ADOPTIUM
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // -processing: annotation processors without a matching annotation are not a bug
    // -serial: we never use Java serialization, so missing serialVersionUID is noise
    // -parameters: Spring binds by parameter name; the Boot plugin adds it to services, not libs
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-Werror", "-parameters"))

    // Error Prone runs only NullAway: every main package is @NullMarked (one package-info.java
    // each, since a package annotation does not reach sub-packages), so an unannotated type is
    // non-null and only @Nullable may hold null. Generated code (jOOQ) is not @NullMarked, so it
    // is skipped.
    options.errorprone {
        disableAllChecks = true
        error("NullAway")
        option("NullAway:OnlyNullMarked", "true")
    }
}

// Tests pass null on purpose (to check a guard) and are not @NullMarked; only main code is checked.
tasks.withType<JavaCompile>().matching { it.name != "compileJava" }.configureEach {
    options.errorprone.enabled = false
}

dependencies {
    // Boot's BOM is the single source of truth for third-party versions, Spring or not.
    // A platform only pins versions; it adds no dependencies by itself.
    val bom = platform(libs.findLibrary("spring-boot-bom").get())
    implementation(bom)
    testImplementation(bom)

    // Lombok writes constructors (e.g. for injection); settings in lombok.config at the root.
    for (configuration in
        listOf("compileOnly", "annotationProcessor", "testCompileOnly", "testAnnotationProcessor")) {
        add(configuration, bom)
        add(configuration, "org.projectlombok:lombok")
    }

    // Annotations only, no runtime behaviour: @NullMarked / @Nullable (JSpecify).
    implementation(libs.findLibrary("jspecify").get())
    errorprone(libs.findLibrary("error-prone-core").get())
    errorprone(libs.findLibrary("nullaway").get())

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Not UTC on purpose: CI runs in UTC, where a timestamp that leaks the server's offset looks
    // correct. In +05:30 it shows.
    systemProperty("user.timezone", "Asia/Kolkata")
}

spotless {
    java {
        // Hand-written code only; the default target also covers generated sources such as jOOQ's.
        target("src/**/*.java")
        googleJavaFormat(libs.findVersion("google-java-format").get().requiredVersion).aosp()
    }
}
