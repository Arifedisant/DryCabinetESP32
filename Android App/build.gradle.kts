plugins {
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
}
// On the author's M: drive the build output stays out of the project folder; elsewhere Gradle's default is used.
if (rootDir.path.startsWith("M:")) allprojects {
    layout.buildDirectory.set(rootDir.toPath().root.resolve("gradle-build/drycabinet").resolve(project.name).toFile())
}
