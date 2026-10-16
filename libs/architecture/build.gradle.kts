plugins {
    id("java-conventions")
    `java-library`
}

dependencies {
    // Services consume this only on their test classpath, where the ArchUnit JUnit engine runs the rules.
    api(libs.archunit.junit5)
}
