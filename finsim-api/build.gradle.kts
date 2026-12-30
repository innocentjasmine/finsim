plugins {
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(project(":finsim-core"))
    implementation(project(":finsim-registry"))
    implementation(project(":finsim-sim"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation(libs.springdoc.openapi.starter.webmvc.ui)
    implementation("com.fasterxml.jackson.core:jackson-databind")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")
    implementation("org.springframework.modulith:spring-modulith-starter-core")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation(libs.archunit.junit5)
    testImplementation(libs.jqwik)
    testImplementation(libs.json.schema.validator)
}

// Invoked only by scripts/payment-load.sh with its own disposable PostgreSQL cluster.
fun registerLoadTask(taskName: String, entryPoint: String) = tasks.register<JavaExec>(taskName) {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.github.mhnuk2007.finsim.load.$entryPoint")
    // Isolate Spring, Flyway and participant configuration from the caller.
    setEnvironment(environment.filterKeys { it.startsWith("LOAD_") || it == "PATH" })
    minHeapSize = "512m"
    maxHeapSize = "512m"
    jvmArgs("-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=4", "-XX:+UseG1GC")
}

registerLoadTask("paymentLoad", "PaymentLoad")
registerLoadTask("faultLoad", "FaultLoad")
registerLoadTask("lifecycleLoad", "LifecycleLoad")
