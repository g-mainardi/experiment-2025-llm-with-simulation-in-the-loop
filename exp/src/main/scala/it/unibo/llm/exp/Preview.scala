package it.unibo.llm.exp

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import dev.langchain4j.http.client.HttpClient
import dev.langchain4j.http.client.HttpClientBuilder
import dev.langchain4j.http.client.HttpRequest
import dev.langchain4j.http.client.SuccessfulHttpResponse
import dev.langchain4j.http.client.sse.ServerSentEventListener
import dev.langchain4j.http.client.sse.ServerSentEventParser
import it.unibo.llm.agent.AgentTask
import it.unibo.llm.agent.Main
import it.unibo.llm.agent.RunRecord
import it.unibo.llm.agent.Task
import it.unibo.llm.agent.Tasks

import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import scala.io.Codec
import scala.io.Source
import scala.jdk.CollectionConverters.*
import scala.util.Try
import scala.util.Using

/** Writes a local page to look at a matrix before launching it (what each cell sends to the model, how many requests it
  * would take, the command) and at the runs already done. It sends no request to the model.
  */
object Preview {

  private val json = new ObjectMapper()

  /** Keeps the body of the request and answers it, so nothing leaves the machine. */
  private class RecordingClient extends HttpClient with HttpClientBuilder {

    val body = new AtomicReference[String]()

    override def execute(request: HttpRequest): SuccessfulHttpResponse = {
      body.set(request.body())
      SuccessfulHttpResponse
        .builder()
        .statusCode(200)
        .body(
          """{"candidates":[{"content":{"role":"model","parts":[{"text":"ok"}]},"finishReason":"STOP"}],"usageMetadata":{}}"""
        )
        .build()
    }

    override def execute(r: HttpRequest, parser: ServerSentEventParser, listener: ServerSentEventListener): Unit =
      throw new UnsupportedOperationException("The agent does not stream")

    override def build(): HttpClient = this

    override def connectTimeout(): Duration = null

    override def connectTimeout(timeout: Duration): HttpClientBuilder = this

    override def readTimeout(): Duration = null

    override def readTimeout(timeout: Duration): HttpClientBuilder = this

  }

  /** The first request of a run, as the agent would send it to Gemini. */
  private[exp] def request(task: Task, cell: Matrix.Cell, serverUrl: String): JsonNode = {
    val client = new RecordingClient
    val model  = Main.gemini(Matrix.Model, "unused").httpClientBuilder(client).build()
    val prompt = task.fullPrompt(cell.pieces, cell.condition)
    new AgentTask(model, prompt, cell.condition, Matrix.MaxRoundTrips, serverUrl).execute()
    json.readTree(client.body.get)
  }

  /** Runs `use` with the URL of an MCP server started on a free port, so it can't be taken for one already running. */
  private def withServer[A](classpath: String, log: Path)(use: String => A): A = {
    val port    = Using.resource(new ServerSocket(0))(_.getLocalPort)
    val process = new ProcessBuilder(Matrix.Java, "-cp", classpath, "it.unibo.llm.mcp.server.ServerMain", port.toString)
      .redirectErrorStream(true)
      .redirectOutput(log.toFile)
      .start()
    val cleanup              = sys.addShutdownHook(process.destroy())
    def listening(): Boolean = Try(new Socket("localhost", port).close()).isSuccess
    try {
      val started = Iterator.continually(listening()).take(300).exists { ready =>
        if (!ready) Thread.sleep(200)
        ready || !process.isAlive
      }
      require(started && process.isAlive, s"The MCP server did not start, see $log")
      use(s"http://localhost:$port/mcp")
    } finally {
      process.destroy()
      cleanup.remove()
    }
  }

  private val logEntry = "(?m)^(?=\\d\\d:\\d\\d:\\d\\d\\.\\d{3} )"

  private val calling = "(?s)\\S+ INFO +AgentTask - Calling (\\w+)(.*)".r

  private val returned = "(?s)\\S+ INFO +AgentTask - \\w+ returned( an error)?:\n(.*)".r

  private val PlotMarker = "<image/png image>"

  /** A tool call read from the logs of a run: arguments by name, result, and the plots as base64 PNGs. */
  private[exp] case class Call(
      name: String,
      arguments: List[(String, String)],
      failed: Boolean = false,
      result: Option[String] = None,
      plots: List[String] = Nil
  )

  /** The tool calls in the terminal output of a run, where each plot is only a marker, with the plots of its debug log. */
  private[exp] def calls(log: String, plots: List[String]): List[Call] =
    log
      .split(logEntry)
      .foldLeft((List.empty[Call], plots)) {
        case ((done, left), calling(name, arguments)) =>
          val named = arguments.split("(?m)^--- (?=\\w+:$)").toList.drop(1).map(_.split(":\n", 2)).collect {
            case Array(argument, value) => argument -> value.stripTrailing
          }
          (Call(name, named) :: done, left)
        case ((call :: done, left), returned(error, result)) =>
          val (own, others) = left.splitAt(result.linesIterator.count(_ == PlotMarker))
          (call.copy(failed = error != null, result = Some(result.stripTrailing), plots = own) :: done, others)
        case (state, _) => state
      }
      ._1
      .reverse

  /** The plots the MCP server returned during a run, in order. */
  private def plots(debugLog: Path): List[String] =
    Using.resource(Source.fromFile(debugLog.toFile, "UTF-8")) {
      _.getLines()
        .filter(_.contains("\"type\":\"image\""))
        .flatMap(_.split("SSE event received: data: ", 2).lift(1))
        .flatMap(json.readTree(_).path("result").path("content").elements().asScala)
        .filter(_.path("type").asText() == "image")
        .map(_.path("data").asText())
        .toList
    }

  /** A run already done, with every copy of its record (e.g. the trials put in `pilot/`), those with logs first;
    * without logs the calls are unknown.
    */
  private[exp] case class Run(files: List[Path], record: JsonNode, calls: Option[List[Call]])

  /** The runs recorded under `dir`, each counted once, without the attempts still being written (`pending/`) and the
    * copies in which `Delivery` puts another program (`delivery/`).
    */
  private[exp] def runs(dir: Path): List[Run] = {
    val files =
      if (Files.isDirectory(dir))
        Using.resource(Files.walk(dir))(_.iterator.asScala.filter(Files.isRegularFile(_)).toList)
      else Nil
    def log(file: Path, extension: String) =
      Some(file.resolveSibling("logs").resolve(file.getFileName.toString.stripSuffix(".json") + extension))
        .filter(Files.exists(_))
    files
      .filter(file =>
        file.toString.endsWith(".json") && !Set("pending", "delivery")(file.getParent.getFileName.toString)
      )
      .map(file => file -> json.readTree(file.toFile))
      .filter((_, record) => record.has("task") && record.has("modelRequests"))
      .sortBy((file, _) => (log(file, ".debug.log").isEmpty, log(file, ".log").isEmpty, file))
      .groupBy((file, record) => Option(record.get("startedAt")).getOrElse(file))
      .values
      .toList
      .map { copies =>
        val (file, record) = copies.head
        val images         = log(file, ".debug.log").fold(Nil)(plots)
        Run(copies.map(_._1), record, log(file, ".log").map(path => calls(Files.readString(path), images)))
      }
      .sortBy(_.files.head)
  }

  /** The cost of the runs already done with the model, task, tools and prompt pieces of a cell. */
  private[exp] def cost(runs: List[Run], task: String, cell: Matrix.Cell): Summary.Cost =
    Summary.cost(runs.map(_.record).filter { record =>
      record.path("model").asText() == Matrix.Model && record.path("task").asText() == task &&
      record.path("condition").asText() == cell.condition && record.path("outcome").asText() != "error" &&
      record.path("pieces").elements().asScala.map(_.asText()).toList == cell.pieces
    })

  private def node(value: Any): JsonNode = value match {
    case json: JsonNode => json
    case map: Map[?, ?] => json.valueToTree(map.map((key, value) => key.toString -> node(value)).asJava)
    case items: Seq[?]  => json.valueToTree(items.map(node).asJava)
    case other          => json.valueToTree(other)
  }

  def main(args: Array[String]): Unit = {
    val Array(serverClasspath, directory, output, k, jobs, cells) = args: @unchecked
    val dir                                                       = Path.of(directory).toAbsolutePath.normalize()
    val done                                                      = runs(dir)
    println(s"${done.size} runs read from $dir")
    val requests = withServer(serverClasspath, Path.of(output, "server.log")) { url =>
      Tasks.all.map(task => task.id -> Matrix.Cells.map(cell => cell.name -> request(task, cell, url)).toMap).toMap
    }
    val data = Map(
      "model"         -> Matrix.Model,
      "maxRoundTrips" -> Matrix.MaxRoundTrips,
      "commit"        -> RunRecord.codeVersion().fold("unknown")((commit, dirty) => commit + (if (dirty) " (dirty)" else "")),
      "directory"     -> dir.toString,
      "defaults"      -> Map("k" -> k.toInt, "jobs" -> jobs.toInt, "cells" -> cells.split(",").toList),
      "tasks"         -> Tasks.all.map(task => Map("id" -> task.id, "description" -> task.description)),
      "cells"         -> Matrix.Cells.map(c => Map("name" -> c.name, "condition" -> c.condition, "pieces" -> c.pieces)),
      "requests"      -> requests,
      "promptParts"   -> Tasks.all
        .map(task =>
          task.id -> Matrix.Cells
            .map(cell =>
              cell.name -> task.promptParts(cell.pieces, cell.condition).map { (file, text) =>
                Map("file" -> s"simulation_agent/src/main/resources/$file", "text" -> text)
              }
            )
            .toMap
        )
        .toMap,
      "costs" -> Tasks.all
        .map(task =>
          task.id -> Matrix.Cells.map { cell =>
            val total = cost(done, task.id, cell)
            cell.name -> Map(
              "runs"         -> total.runs,
              "requests"     -> total.requests,
              "inputTokens"  -> total.input,
              "outputTokens" -> total.output
            )
          }.toMap
        )
        .toMap,
      "runs" -> done.map { run =>
        val calls = run.calls.map(_.map { call =>
          Map(
            "name"      -> call.name,
            "arguments" -> call.arguments.toMap,
            "failed"    -> call.failed,
            "result"    -> call.result.orNull,
            "plots"     -> call.plots
          )
        })
        Map("files" -> run.files.map(dir.relativize(_).toString), "record" -> run.record, "calls" -> calls.orNull)
      }
    )
    val page = Path.of(output, "index.html")
    // The data sit in a script element, which a "</script>" in a program would close
    val embedded = json.writeValueAsString(node(data)).replace("<", "\\u003c")
    Files.writeString(
      page,
      Using.resource(Source.fromResource("preview.html")(using Codec.UTF8))(_.mkString).replace("__DATA__", embedded)
    )
    println(s"Open ${page.toUri}")
  }

}
