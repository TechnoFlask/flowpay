package io.github.technoflask.flowpay.notification;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import io.github.technoflask.flowpay.architecture.ArchitectureRules;

@AnalyzeClasses(
        packagesOf = NotificationServiceApplication.class,
        importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest static final ArchTests common = ArchTests.in(ArchitectureRules.class);
}
