// 1) Plugins must come first in Kotlin DSL
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// 2) Force JavaPoet on the buildscript (plugin) classpath
buildscript {
    configurations.matching { it.name == "classpath" }.all {
        resolutionStrategy {
            force("com.squareup:javapoet:1.13.0")
        }
    }
}

// 3) Force JavaPoet across all project configurations
subprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "com.squareup" && requested.name == "javapoet") {
                useVersion("1.13.0")
            }
        }
        resolutionStrategy.force("com.squareup:javapoet:1.13.0")
    }
}

// (Remove the allprojects { ... } block entirely)
