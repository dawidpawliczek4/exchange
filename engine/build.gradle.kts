plugins {
    `java-library`
    id("buildsrc.convention.spotless")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    // `api`, not `implementation`: Trade and PlaceOrderCommand appear in OrderService's public
    // signatures, so consumers of :engine legitimately need :contracts on their compile classpath.
    api(project(":contracts"))

    testImplementation(libs.junitJupiter)
    testImplementation(libs.jqwik)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
