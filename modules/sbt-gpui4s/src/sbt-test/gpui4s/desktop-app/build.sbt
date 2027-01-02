import scala.sys.process.*

ThisBuild / scalaVersion := "3.3.7"

/* ---- An app, as in the docs. ---- */

lazy val app = (project in file("."))
  .enablePlugins(Gpui4sPlugin)
  .settings(
    name := "desktop-app",
    libraryDependencies ++= List(
      "io.kevinlee" %% "gpui4s-runtime"  % gpui4sVersion.value,
      "qa.hedgehog" %% "hedgehog-runner" % "0.16.0" % Test,
      "qa.hedgehog" %% "hedgehog-sbt"    % "0.16.0" % Test,
    ),
  )

/* ---- The rest is only for the test. ---- */

// An own cache, so that a result of an earlier run cannot hide an error.
Global / localCacheDirectory := (LocalRootProject / baseDirectory).value / "cache"

/* Prints the protocol version that the linked library gives. It opens no window. */
lazy val probe = (project in file("probe"))
  .enablePlugins(Gpui4sPlugin)
  .settings(libraryDependencies += "io.kevinlee" %% "gpui4s-runtime" % gpui4sVersion.value)

lazy val checkNoRust = taskKey[Unit]("Fails when this sbt can find a Rust toolchain")
checkNoRust := Def.uncached {
  val folders = sys.env.getOrElse("PATH", "").split(java.io.File.pathSeparator).toList
  val found   = for {
    folder <- folders
    tool   <- List("cargo", "rustc", "rustup")
    path = new java.io.File(folder, tool)
    if path.exists
  } yield path
  if (found.nonEmpty) sys.error(s"The PATH has a Rust toolchain: ${found.mkString(", ")}")
}

lazy val checkLibraryFolder = taskKey[Unit]("The library comes from the jar and not from a build of Cargo")
checkLibraryFolder := Def.uncached {
  val base = baseDirectory.value.getCanonicalPath
  List((Compile / gpui4sShimLibrary).value, (Test / gpui4sShimLibrary).value).foreach { library =>
    val path = library.file.getCanonicalPath
    if (!path.startsWith(base)) sys.error(s"$path is not below $base")
  }
}

lazy val checkProbe = inputKey[Unit]("Links the probe, and compares the version that it prints")
checkProbe := {
  val expected = Def.spaceDelimited("<version>").parsed.mkString(" ")
  val binary   = fileConverter.value.toPath((probe / Compile / nativeLink).value).toString
  val printed  = Process(binary).!!.trim
  if (printed != expected) sys.error(s"The probe printed `$printed`, and not `$expected`")
}

lazy val checkLinkError = inputKey[Unit]("The app gets no library, and the error has the given text")
checkLinkError := {
  val expected = Def.spaceDelimited("<text>").parsed.mkString(" ")
  (Compile / gpui4sShimLibrary).result.value match {
    case Result.Value(library) => sys.error(s"The app got a library: $library")
    case Result.Inc(failure) =>
      val messages = Incomplete.allExceptions(failure).map(_.getMessage).mkString(" ")
      if (!messages.contains(expected)) sys.error(s"`$expected` is not in: $messages")
  }
}

lazy val useCopyOfJar = taskKey[Unit]("Copies the jar with the library, so that the test can change it")
useCopyOfJar := Def.uncached(IO.copyFile((probe / gpui4sShimJar).value, baseDirectory.value / "shim.jar"))

lazy val makeStubJar = taskKey[Unit]("Replaces the copy by a library whose protocol version is 42")
makeStubJar := Def.uncached {
  val base    = baseDirectory.value
  val work    = base / "stub-work"
  val folder  = work / "gpui4s-shim"
  val library = folder / "libgpui4s_shim_c.a"
  // The linking options stay the same, so only the content of the library is new.
  IO.unzip(base / "shim.jar", work)
  IO.delete(library)
  def run(command: String*): Unit =
    if (Process(command).! != 0) sys.error(s"Failed: ${command.mkString(" ")}") else ()
  run("clang", "-c", (base / "stub" / "stub.c").getPath, "-o", (work / "stub.o").getPath)
  run("ar", "rcs", library.getPath, (work / "stub.o").getPath)
  IO.zip(IO.listFiles(folder).toList.map(file => file -> s"gpui4s-shim/${file.getName}"), base / "shim.jar", None)
}
