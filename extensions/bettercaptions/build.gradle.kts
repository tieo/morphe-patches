import com.android.build.api.dsl.ApplicationExtension

dependencies {
    // Everything this patch stands on is already in the app, put there by Morphe's own
    // extensions. Compiling against them without shipping them keeps this extension to
    // its own classes.
    compileOnly(libs.morphe.extensions.library)
    compileOnly(project(":extensions:shared:library"))
    compileOnly(project(":extensions:shared-youtube:library"))
    compileOnly(project(":extensions:shared-youtube:stub"))
    compileOnly(project(":extensions:bettercaptions:stub"))
    compileOnly(project(":extensions:youtube:stub"))
    compileOnly(libs.annotation)

    // The caption pairing, timing and dictionary-ranking logic is plain Java under
    // its Android-facing methods; it is tested directly against synthetic data
    // rather than through the app, so a change to what a caption says is caught in
    // seconds rather than after a rebuild and an emulator run.
    testImplementation(libs.junit)
    // The org.json the app has is Android's, which is a stub in a plain JVM test; the
    // real one lets a track list YouTube actually sent be parsed in a test.
    testImplementation(libs.json)
}

configure<ApplicationExtension> {
    defaultConfig {
        minSdk = 26
    }
}
