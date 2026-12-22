package it.unibo.llm.agent

import com.fasterxml.jackson.databind.ObjectMapper
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.exception.RetriableException
import dev.langchain4j.exception.TimeoutException
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.request.ChatRequest
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.output.TokenUsage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

import java.time.OffsetDateTime
import scala.jdk.CollectionConverters.*

class AgentSupportTest {

  @Rule def temporary: TemporaryFolder = folder

  private val folder = new TemporaryFolder()

  private val json = new ObjectMapper()

  private val request = ChatRequest.builder().messages(UserMessage.from("ping")).modelName("test-model").build()

  private def okResponse(input: Int, output: Int): ChatResponse = ChatResponse
    .builder()
    .aiMessage(AiMessage.from("ok"))
    .tokenUsage(new TokenUsage(input, output))
    .build()

  private def retryable(delaySeconds: String, status: String = "UNAVAILABLE"): RetriableException =
    new RetriableException(
      s"""{"error":{"status":"$status","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"$delaySeconds"}]}}""",
      null
    )

  @Test def backoffCapsWithoutOverflow(): Unit = {
    assert(RetryingChatModel.backoffSeconds(0) == 5)
    assert(RetryingChatModel.backoffSeconds(1) == 10)
    assert(RetryingChatModel.backoffSeconds(2) == 20)
    assert(RetryingChatModel.backoffSeconds(3) == 40)
    assert(RetryingChatModel.backoffSeconds(4) == 60)
    assert(RetryingChatModel.backoffSeconds(31) == 60)
  }

  @Test def retriesAndCountsTokens(): Unit = {
    val outcomes = Iterator[() => ChatResponse](
      () => throw retryable("-1s"),
      () => throw retryable("-1s"),
      () => okResponse(12, 5)
    )
    val stub: ChatModel = new ChatModel {
      override def doChat(req: ChatRequest): ChatResponse = outcomes.next()()
    }
    val retrying = new RetryingChatModel(stub, maxRetries = 5)
    val response = retrying.chat(request)
    assert(response.aiMessage().text() == "ok")
    assert(retrying.cost == RetryingChatModel.Cost(requests = 3, retries = 2, inputTokens = 12, outputTokens = 5))
  }

  @Test def stopsImmediatelyOnDailyQuotaAndRespectsTimeoutLimit(): Unit = {
    val dailyError = new RetriableException(
      """{"error":{"status":"RESOURCE_EXHAUSTED","details":[{"violations":[{"quotaId":"GenerateRequestsPerDay"}]}]}}""",
      null
    )
    val dailyModel = new RetryingChatModel(
      new ChatModel {
        override def doChat(req: ChatRequest): ChatResponse = throw dailyError
      },
      maxRetries = 5
    )
    val dailyFailed =
      try { dailyModel.chat(request); false }
      catch { case _: RetriableException => true }
    assert(dailyFailed && dailyModel.cost == RetryingChatModel.Cost(requests = 1, retries = 0))

    val timeoutModel = new RetryingChatModel(
      new ChatModel {
        override def doChat(req: ChatRequest): ChatResponse = throw new TimeoutException(
          """{"error":{"status":"DEADLINE_EXCEEDED","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"-1s"}]}}""",
          null
        )
      },
      maxRetries = 5,
      maxTimeoutRetries = 1
    )
    val timeoutFailed =
      try { timeoutModel.chat(request); false }
      catch { case _: TimeoutException => true }
    assert(timeoutFailed && timeoutModel.cost == RetryingChatModel.Cost(requests = 2, retries = 1))
  }

  @Test def runRecordWritesEmptyAndMultiElementPiecesArrays(): Unit = {
    val dir  = folder.newFolder().toPath
    val task = Tasks.all.head
    val now  = OffsetDateTime.parse("2026-12-22T00:00:00Z")

    def writeAndReadPieces(pieces: List[String], name: String): List[String] = {
      val path = RunRecord.write(
        model = "test-model", temperature = None, maxRoundTrips = 1, task = task, pieces = pieces, condition = "none",
        startedAt = now, outcome = "answered", error = None, answer = Some("ok"), calls = Nil,
        cost = RetryingChatModel.Cost(requests = 1), path = Some(dir.resolve(name))
      )
      val tree = json.readTree(path.toFile)
      assert(tree.has("pieces") && tree.get("pieces").isArray, tree)
      tree.get("pieces").elements().asScala.map(_.asText()).toList
    }

    assert(writeAndReadPieces(Nil, "empty.json") == Nil)
    assert(writeAndReadPieces(List("goal", "scala3", "api"), "many.json") == List("goal", "scala3", "api"))
  }

}
