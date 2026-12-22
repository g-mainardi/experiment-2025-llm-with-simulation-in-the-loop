package it.unibo.llm.agent

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import dev.langchain4j.data.message.ImageContent
import dev.langchain4j.data.message.TextContent
import dev.langchain4j.mcp.McpToolProvider
import dev.langchain4j.mcp.client.transport.http.StreamableHttpMcpTransport
import dev.langchain4j.mcp.client.DefaultMcpClient
import dev.langchain4j.mcp.client.McpToolResultConverter
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.service.AiServices
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler
import dev.langchain4j.service.tool.ToolExecutionErrorHandler
import dev.langchain4j.service.tool.ToolExecutionResult
import dev.langchain4j.service.tool.ToolProvider

import java.util.{List => JList}
import java.util.{Map => JMap}
import scala.jdk.CollectionConverters._
import scala.util.Using

trait Assistant {

  def chat(message: String): String

}

/** The default converter only accepts text: MCP image blocks (the simulation plot) reach the model as images. */
object ImageToolResultConverter extends McpToolResultConverter {

  override def convert(content: JList[JMap[String, Object]], isError: Boolean): ToolExecutionResult = {
    val contents = content.asScala.toList.map { item =>
      item.get("type") match {
        case "text"  => TextContent.from(String.valueOf(item.get("text")))
        case "image" => ImageContent.from(item.get("data").toString, item.get("mimeType").toString)
        case other   => throw new IllegalArgumentException(s"Unsupported MCP content type: $other")
      }
    }
    ToolExecutionResult.builder().isError(isError).resultContents(contents.asJava).build()
  }

}

/** Runs the prompt with the server's tools, for at most maxRoundTrips rounds of tool calls (maxRoundTrips + 1 model
  * requests, without retries).
  */
/** A tool call: tool name, JSON arguments, and whether the tool returned an error. */
final case class ToolCall(name: String, arguments: JsonNode, failed: Boolean)

class AgentTask(
    model: ChatModel,
    prompt: String,
    condition: String,
    maxRoundTrips: Int,
    serverUrl: String = "http://localhost:8080/mcp"
) {

  private val logger = org.slf4j.LoggerFactory.getLogger("AgentTask")

  private val json = new ObjectMapper()

  // Filled by the hooks of the tool loop, so the calls are there also when the run ends with an exception
  private var recorded = Vector.empty[ToolCall]

  /** Tool calls of the run so far, in order. */
  def calls: Vector[ToolCall] = recorded

  // The MCP client connects when built: built here, a server that is down fails the run, not the task's creation
  def execute(): String = if (condition == "none") assistant(None).chat(prompt)
  else {
    val transport = new StreamableHttpMcpTransport.Builder()
      .url(serverUrl)
      .logResponses(true)
      .logRequests(true)
      .build()
    Using.resource(
      new DefaultMcpClient.Builder()
        .transport(transport)
        .toolResultConverter(ImageToolResultConverter)
        .build()
    ) { mcpClient =>
      val tools = McpToolProvider.builder().mcpClients(mcpClient)
      condition match {
        case "compile"  => tools.filterToolNames("compile_code")
        case "simulate" => tools.filterToolNames("simulate_code")
        case _          => ()
      }
      assistant(Some(tools.build())).chat(prompt)
    }
  }

  // AiServices runs the tool loop: model -> MCP tool -> tool result back to the model, until a final answer
  // Without a tool provider the model answers at once: the hooks and the round trip limit never come into play
  private def assistant(tools: Option[ToolProvider]) = AiServices
    .builder(classOf[Assistant])
    .chatModel(model)
    .toolProvider(tools.orNull)
    .maxToolCallingRoundTrips(maxRoundTrips)
    // Wrong arguments: the model reads why and can retry
    .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
    // Failed compilations and simulations are tool results with isError, which the MCP client turns into errors
    // visible to the LLM; anything else is an infrastructure failure (server down) and ends the run
    .toolExecutionErrorHandler(ToolExecutionErrorHandler.failInvocationUnlessVisibleToLlm())
    .beforeToolExecution { e =>
      val arguments = json.readTree(e.request().arguments())
      recorded = recorded :+ ToolCall(e.request().name(), arguments, failed = false)
      // Arguments are JSON with escaped newlines: print each one as plain text, so the code is readable
      val args = arguments.properties().asScala.map { entry =>
        s"\n--- ${entry.getKey}:\n${entry.getValue.asText()}"
      }
      logger.info("Calling {}{}", e.request().name(), args.mkString)
    }
    .afterToolExecution { e =>
      // Tools run one at a time: this is the call the last beforeToolExecution added
      recorded = recorded match {
        case init :+ last => init :+ last.copy(failed = e.hasFailed)
        case empty        => empty
      }
      val result = e.resultContents().asScala.map {
        case text: TextContent   => text.text()
        case image: ImageContent => s"<${image.image().mimeType()} image>"
        case other               => other.toString
      }
      logger.info("{} returned{}:\n{}", e.request().name(), if (e.hasFailed) " an error" else "", result.mkString("\n"))
    }
    .build()

}

object AgentTask {

  /** LangChain4j 1.23 throws a plain RuntimeException ("Something is wrong, exceeded N tool calling round trips
    * (maxToolCallingRoundTrips)") when the model still calls tools after the last round trip.
    */
  def exceededRoundTrips(e: Throwable): Boolean =
    e.getClass == classOf[RuntimeException] && String.valueOf(e.getMessage).contains("(maxToolCallingRoundTrips)")

}
