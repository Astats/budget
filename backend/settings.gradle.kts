rootProject.name = "budget"

dependencyResolutionManagement {
    // Every dependency comes from Maven Central; build scripts may not add their own repositories.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories { mavenCentral() }
}
