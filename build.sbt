import org.goldenport.cozy.CozyPlugin.autoImport._
import org.goldenport.cozy.CozyProjectIdentityEvidence
import sbt.Keys.*

lazy val projectIdentityEvidence = settingKey[CozyProjectIdentityEvidence]("Admitted project.yaml component identity evidence")

lazy val root = project
  .in(file("."))
  .enablePlugins(org.goldenport.cozy.CozyPlugin)
  .settings(
    projectIdentityEvidence := UserNotificationProjectYamlBuild.admitted(cozyProjectMetadata.value, scalaBinaryVersion.value),
    organization := UserNotificationProjectYamlBuild.organization(projectIdentityEvidence.value),
    moduleName := UserNotificationProjectYamlBuild.moduleName(projectIdentityEvidence.value),
    name := moduleName.value,
    version := UserNotificationProjectYamlBuild.version(projectIdentityEvidence.value),
    scalaVersion := UserNotificationProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.scalaVersion"),

    resolvers += Resolver.defaultLocal,
    resolvers += Resolver.file("Local Ivy", file(Path.userHome.absolutePath + "/.ivy2/local"))(Resolver.ivyStylePatterns),
    resolvers += "Local Maven Repository" at ("file://" + Path.userHome.absolutePath + "/.m2/repository"),
    resolvers += "SimpleModeling.org" at "https://www.simplemodeling.org/repository/maven",
    libraryDependencies ++= UserNotificationProjectYamlBuild.dependencies(cozyProjectMetadata.value),
    dependencyOverrides ++= Seq(
      "org.goldenport" % "cncf-collaborator-api" %
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.goldenport", "cncf-collaborator-api"),
      "org.scala-lang.modules" %% "scala-xml" % "2.1.0",
      "org.scala-lang.modules" %% "scala-parser-combinators" % "2.3.0"
    ),

    cozyGeneratorBackend := "cozy",
    cozyDelegateProjectDir := None,
    cozyDelegateCoursierVersion := Some(
      UserNotificationProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.cozyVersion")
    ),
    cozyGenerationVersionOverrides ++= Map(
      "generation.versions.cncf" ->
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.goldenport", "goldenport-cncf"),
      "generation.versions.simplemodeling-model" ->
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.simplemodeling", "simplemodeling-model"),
      "generation.versions.cncf-collaborator-api" ->
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.goldenport", "cncf-collaborator-api")
    ),
    cozyCarName := UserNotificationProjectYamlBuild.carBaseName(projectIdentityEvidence.value),
    cozyManifestMetadata ++=
      cozyProjectMetadata.value.mapUnder("packaging.car.manifest_metadata") ++
        UserNotificationProjectYamlBuild.manifestMetadata(projectIdentityEvidence.value),
    Test / unmanagedSourceDirectories += baseDirectory.value / "src" / "maintenance" / "scala",
    versionScheme := Some("early-semver")
  )
