import org.goldenport.cozy.CozyPlugin.autoImport._
import sbt.Keys.*

lazy val root = project
  .in(file("."))
  .enablePlugins(org.goldenport.cozy.CozyPlugin)
  .settings(
    organization := UserNotificationProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.organization"),
    name := UserNotificationProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.name"),
    version := UserNotificationProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.component.version"),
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
    cozyDelegateCommand := Seq("cozy"),
    cozyGenerationVersionOverrides ++= Map(
      "generation.versions.cncf" ->
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.goldenport", "goldenport-cncf"),
      "generation.versions.simplemodeling-model" ->
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.simplemodeling", "simplemodeling-model"),
      "generation.versions.cncf-collaborator-api" ->
        UserNotificationProjectYamlBuild.dependencyVersion(cozyProjectMetadata.value, "org.goldenport", "cncf-collaborator-api")
    ),
    cozyManifestMetadata ++=
      cozyProjectMetadata.value.mapUnder("packaging.car.manifest_metadata") ++
        Map("component" -> UserNotificationProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "project.component.name")),
    versionScheme := Some("early-semver")
  )
