package it.unibo.llm.exp

import it.unibo.llm.agent.Tasks

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

import java.nio.file.Files

class PreviewTest {

  @Rule def temporary: TemporaryFolder = folder

  private val folder = new TemporaryFolder()

  // Captured from the agent's own client, with no server and no key: a request that got out would fail
  @Test def theRequestHoldsThePromptOfTheCell(): Unit = {
    val task = Tasks.all.head
    val cell = Matrix.cell("base-none")
    val sent = Preview.request(task, cell, "http://localhost:1/mcp")
    val text = sent.path("contents").path(0).path("parts").path(0).path("text").asText()
    assert(text == task.fullPrompt(cell.pieces, cell.condition))
    val files = task.promptParts(cell.pieces, cell.condition).map((file, _) => file)
    assert(files.head == "prompts/circle-goal.txt" && files.last == "tasks/circle-control.scala.txt", files)
    assert(sent.path("tools").isEmpty, sent)
  }

  @Test def callsComeFromTheLogsAndCostsFromTheMatchingRuns(): Unit = {
    val dir                                             = folder.newFolder().toPath
    def record(task: String, requests: Int, start: Int) =
      s"""{"model":"${Matrix.Model}","task":"$task","pieces":[],"condition":"full","startedAt":"$start","outcome":"answered","inputTokens":10,"outputTokens":3,"modelRequests":$requests,"durationSeconds":1}"""
    val name = "bare-full--circle-control--r01"
    List("logs", "pilot", "pending", "delivery").foreach(sub => Files.createDirectory(dir.resolve(sub)))
    Files.writeString(dir.resolve(s"$name.json"), record("circle-control", 4, 1))
    Files.writeString(dir.resolve("bare-full--circle-control--r02.json"), record("circle-control", 2, 2))
    Files.writeString(dir.resolve("bare-full--circle-bug-half--r01.json"), record("circle-bug-half", 9, 3))
    // A copy of the first record, and an attempt still being written
    Files.writeString(dir.resolve(s"pilot/$name.json"), record("circle-control", 4, 1))
    Files.writeString(dir.resolve(s"pending/$name.json"), "{")
    // The copy of exp.delivery holds the program of the answer, not the one the matrix judged
    Files.writeString(dir.resolve(s"delivery/$name.json"), record("circle-control", 4, 1))
    Files.writeString(
      dir.resolve(s"logs/$name.log"),
      """10:00:00.000 INFO  AgentTask - Calling compile_code
        |--- program:
        |class A
        |10:00:01.000 INFO  AgentTask - compile_code returned an error:
        |ERROR: one at line 1
        |ERROR: two at line 2
        |10:00:02.000 INFO  AgentTask - Calling simulate_code
        |--- program:
        |class B {
        |
        |}
        |--- timeout:
        |30
        |10:00:03.000 INFO  AgentTask - simulate_code returned:
        |<image/png image>
        |10:00:04.000 INFO  SimulationAgentMain - Agent result: done
        |""".stripMargin
    )
    Files.writeString(
      dir.resolve(s"logs/$name.debug.log"),
      """2026-12-22 10:00:03.000 [w] INFO  MCP - SSE event received: data: {"result":{"content":[{"type":"image","data":"UE5H"}]}}
        |""".stripMargin
    )
    val runs = Preview.runs(dir)
    assert(runs.size == 3, runs)
    val copied = runs.find(_.files.size > 1)
    assert(copied.map(_.files).contains(List(dir.resolve(s"$name.json"), dir.resolve(s"pilot/$name.json"))), runs)
    assert(
      copied
        .flatMap(_.calls)
        .contains(
          List(
            Preview.Call(
              "compile_code",
              List("program" -> "class A"),
              failed = true,
              Some("ERROR: one at line 1\nERROR: two at line 2")
            ),
            Preview.Call(
              "simulate_code",
              List("program" -> "class B {\n\n}", "timeout" -> "30"),
              result = Some("<image/png image>"),
              plots = List("UE5H")
            )
          )
        ),
      runs
    )
    val cost = Preview.cost(runs, "circle-control", Matrix.cell("bare-full"))
    assert((cost.runs, cost.requests) == (2, 6L), cost)
    assert(Preview.cost(runs, "circle-control", Matrix.cell("base-full")).runs == 0)
  }

}
