package it.unibo.llm.agent

import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel
import dev.langchain4j.model.ollama.OllamaChatModel

import java.time.OffsetDateTime

object Main {

  private val logger = org.slf4j.LoggerFactory.getLogger("SimulationAgentMain")

  private val DefaultMaxRoundTrips = 20

  private enum Outcome(val label: String, val answer: Option[String], val error: Option[String]) {

    case Answered(text: String) extends Outcome("answered", Some(text), None)

    case Limit extends Outcome("limit", None, None)

    case Failed(message: String) extends Outcome("error", None, Option(message))

  }

  private val Usage =
    s"""Usage: simulation_agent.run <model> <task id> [--option=value ...]
       |  --pieces=a,b,...       prompt pieces, comma separated; `${Tasks.Goal}` is the task's goal (default: none)
       |  --condition=c          tools the model gets: ${Tasks.Conditions.mkString(" | ")} (default full)
       |  --max-round-trips=n    rounds of tool calls before the run stops (default $DefaultMaxRoundTrips)
       |  --record=path          where to write the run record (default runs/<start time>-<task>-<model>.json)""".stripMargin

  private def usageError(message: String): Nothing = {
    logger.error("{}\n{}\nTasks: {}", message, Usage, Tasks.all.map(_.id).mkString(", "))
    sys.exit(2)
  }

  private val LogRequestsAndResponses = true

  /** The Gemini client of the runs. The preview of the matrix uses it too, with an HTTP client that sends nothing. */
  def gemini(modelName: String, apiKey: String): GoogleAiGeminiChatModel.GoogleAiGeminiChatModelBuilder =
    GoogleAiGeminiChatModel
      .builder()
      .apiKey(apiKey)
      .modelName(modelName)
      // Gemini 3 rejects tool calls sent back without their thought signatures
      .returnThinking(true)
      .sendThinking(true)
      .maxRetries(0) // RetryingChatModel retries instead
      .logRequestsAndResponses(LogRequestsAndResponses)

  def main(args: Array[String]): Unit = {
    val (flags, positional) = args.toList.partition(_.startsWith("--"))
    val options             = flags.map { flag =>
      flag.drop(2).split("=", 2) match {
        case Array(name, value) => name -> value
        case _                  => usageError(s"Option $flag needs a value")
      }
    }.toMap
    (options.keySet -- Set("pieces", "condition", "max-round-trips", "record")).foreach(name =>
      usageError(s"Unknown option --$name")
    )
    val (modelName, taskId) = positional match {
      case List(model, task) => (model, task)
      case _                 => usageError("Expected a model and a task id")
    }
    val pieces = options.get("pieces").fold(Tasks.DefaultPieces)(_.split(",").map(_.trim).filter(_.nonEmpty).toList)
    pieces.filterNot(Tasks.pieceExists) match {
      case Nil     => ()
      case missing =>
        usageError(s"No prompt piece ${missing.mkString(", ")} in simulation_agent/src/main/resources/prompts")
    }
    val maxRoundTrips = options.get("max-round-trips").fold(DefaultMaxRoundTrips) { value =>
      value.toIntOption.filter(_ > 0).getOrElse(usageError(s"--max-round-trips must be a positive integer: $value"))
    }
    val condition = options.getOrElse("condition", "full")
    if (!Tasks.Conditions.contains(condition)) usageError(s"Unknown condition $condition")
    val agentTask = Tasks.byId(taskId).getOrElse(usageError(s"Unknown task $taskId"))
    logger.info(
      "Starting simulation agent with model {} on task {}, condition {}, prompt pieces {}, at most {} round trips",
      modelName, taskId, condition, pieces.mkString(","), maxRoundTrips
    )
    // Gemini 3.5 Flash-Lite and later ignore temperature, top_p and top_k, and Google asks to stop sending them
    // (later generations will answer 400): the record says null, the model's own sampling
    val (temperature, chatModel) =
      if (modelName.toLowerCase.startsWith("gemini"))
        None -> gemini(modelName, System.getenv("GOOGLE_API_KEY")).build()
      else {
        val ollamaTemperature = 0.0
        Some(ollamaTemperature) -> OllamaChatModel
          .builder()
          .temperature(ollamaTemperature)
          .logRequests(LogRequestsAndResponses)
          .logResponses(LogRequestsAndResponses)
          .modelName(modelName)
          .baseUrl("http://localhost:11434")
          .build()
      }
    // Ollama goes through RetryingChatModel too, which counts requests and tokens for the run record
    val model     = new RetryingChatModel(chatModel)
    val task      = new AgentTask(model, agentTask.fullPrompt(pieces, condition), condition, maxRoundTrips)
    val startedAt = OffsetDateTime.now()
    val outcome   =
      try {
        val answer = task.execute()
        logger.info("Agent result: {}", answer)
        Outcome.Answered(answer)
      } catch {
        case e: Exception if AgentTask.exceededRoundTrips(e) =>
          logger.warn("Agent stopped: no final answer after {} tool calling round trips", maxRoundTrips)
          Outcome.Limit
        case e: Exception =>
          val message = RetryingChatModel.geminiError(e).map(_.path("message").asText()).getOrElse(e.getMessage)
          logger.error("Agent failed: {}", message)
          logger.debug("Agent failure", e)
          Outcome.Failed(message)
      }
    val record = RunRecord.write(
      modelName,
      temperature,
      maxRoundTrips,
      agentTask,
      pieces,
      condition,
      startedAt,
      outcome.label,
      outcome.error,
      outcome.answer,
      task.calls,
      model.cost,
      options.get("record").map(java.nio.file.Path.of(_))
    )
    logger.info("Run record: {} ({} model requests)", record, model.cost.requests)
    outcome match {
      case Outcome.Failed(_)                   => sys.exit(1)
      case Outcome.Answered(_) | Outcome.Limit => ()
    }
  }

}
