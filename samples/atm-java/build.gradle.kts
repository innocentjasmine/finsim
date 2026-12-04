// Sample ATM institution: an independent Spring Boot ATM terminal implementing /finsim/v1/atm/*.
// It deliberately does NOT depend on finsim-core or any other FinSim module, to prove that
// an ATM participant only needs the HTTP contract.
plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
