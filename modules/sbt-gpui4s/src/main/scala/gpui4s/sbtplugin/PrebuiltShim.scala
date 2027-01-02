package gpui4s.sbtplugin

import java.io.{File, FileInputStream, StringReader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, StandardCopyOption}
import java.security.MessageDigest
import java.util.Properties

import scala.util.{Try, Using}

import sbt.io.IO

/** The content of the jar with a prebuilt library: the library and a properties file with its linking options.
  * So an app that has no Cargo knows the system libraries, and the list always fits to the library.
  *
  * @author Kevin Lee
  * @since 2027-01-02
  */
object PrebuiltShim {

  private val Folder = "gpui4s-shim"

  val LibraryPath: String    = s"$Folder/${ShimLibrary.FileName}"
  val PropertiesPath: String = s"$Folder/shim.properties"

  private val LinkingOptionsKey = "linking-options"

  /** The text of the properties file. An option has no spaces, because rustc separates them with spaces. */
  def renderProperties(linkingOptions: List[String]): String =
    s"$LinkingOptionsKey=${linkingOptions.mkString(" ")}\n"

  def parseProperties(text: String): Option[List[String]] = {
    val properties = new Properties()
    properties.load(new StringReader(text))
    Option(properties.getProperty(LinkingOptionsKey)).map(_.trim.split("\\s+").toList.filter(_.nonEmpty))
  }

  /** Unpacks the jar into a folder below `parent` that has the hash of the jar as its name.
    *
    * So a new jar with the same name and the same version, for example a snapshot, gives a new folder and a new link.
    * The folder appears only when it is complete.
    */
  def unpack(jar: File, parent: File): Either[ShimError, ShimLibrary] = {
    def broken(reason: String): ShimError = ShimError.BrokenArtifact(jar, reason)

    // sbt links `Compile` and `Test` at the same time, and both unpack the same jar.
    PrebuiltShim.synchronized {
      for {
        hash <- Try(sha256(jar)).toEither.left.map(failure => broken(failure.toString))
        folder = new File(parent, hash)
        _ <- Try(if (folder.isDirectory) () else unpackInto(jar, folder))
               .toEither
               .left
               .map(failure => broken(failure.toString))
        library    = new File(folder, LibraryPath)
        properties = new File(folder, PropertiesPath)
        _              <- Either.cond(library.isFile, (), broken(s"it has no $LibraryPath"))
        _              <- Either.cond(properties.isFile, (), broken(s"it has no $PropertiesPath"))
        linkingOptions <- parseProperties(IO.read(properties, StandardCharsets.UTF_8))
                            .toRight(broken(s"$PropertiesPath has no $LinkingOptionsKey"))
      } yield ShimLibrary(library, linkingOptions, hash)
    }
  }

  private def unpackInto(jar: File, folder: File): Unit = {
    val parent     = folder.getParentFile
    IO.createDirectory(parent)
    val unfinished = Files.createTempDirectory(parent.toPath, "unfinished-")
    val _          = IO.unzip(jar, unfinished.toFile)
    val _          = Files.move(unfinished, folder.toPath, StandardCopyOption.ATOMIC_MOVE)
  }

  private def sha256(file: File): String =
    Using.resource(new FileInputStream(file)) { stream =>
      val digest = MessageDigest.getInstance("SHA-256")
      val buffer = new Array[Byte](1024 * 1024)
      Iterator
        .continually(stream.read(buffer))
        .takeWhile(_ >= 0)
        .foreach(length => digest.update(buffer, 0, length))
      digest.digest().map(byte => f"$byte%02x").mkString
    }

}
