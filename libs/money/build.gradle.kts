plugins {
    id("java-conventions")
    `java-library`
}

// Plain Java on purpose: no dependencies, so Money can't pick up a framework (ADR-0004).
