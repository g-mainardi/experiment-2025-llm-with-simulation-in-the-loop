package it.unibo.llm.exp

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

import java.nio.file.Files
import java.nio.file.Path

class DeliveryTest {

  @Rule def temporary: TemporaryFolder = folder

  private val folder = new TemporaryFolder()

  private val json = new ObjectMapper()

  private def source(pick: String) =
    s"package it.unibo.scafi\n\nclass CircleFormation {\n  slots.$pick(_._2)\n}\n\nobject CircleFormation {\n}"

  private def fenced(program: String) = s"I fixed it.\n\n```scala\n$program\n```\n"

  @Test def programInTheAnswer(): Unit = {
    val program = source("minBy")
    assert(Delivery.program(fenced(program)).map(_.trim).contains(program))
    // The changed lines repeated after the full program are not the program
    assert(
      Delivery.program(fenced(program) + "Changed:\n```scala\nslots.minBy(_._2)\n```").map(_.trim).contains(program)
    )
    // Source without fences, alone and followed by prose
    assert(Delivery.program(program).contains(program))
    assert(Delivery.program(s"Final program:\n\n$program\n\n- Swapped `{maxBy}` and minBy.").contains(program))
    assert(Delivery.program("Nothing needed changing.").isEmpty)
  }

  @Test def verdictsOfTheDeliveredPrograms(): Unit = {
    val dir                                                                                             = folder.newFolder().toPath
    def write(run: String, checked: String, answer: Option[String], outcome: String = "answered"): Path = {
      val record = json.createObjectNode()
      record
        .put("task", run.split("--")(1))
        .put("outcome", outcome)
        .put("finalProgram", checked)
        .put("answer", answer.orNull)
      record.set[ObjectNode]("evaluation", judge(checked))
      Files.writeString(dir.resolve(s"$run.json"), json.writeValueAsString(record))
    }
    // Stands for the oracle: only the program with minBy is right
    def judge(program: String): ObjectNode = {
      val passed     = program.contains("minBy")
      val evaluation = json.createObjectNode().put("passed", passed)
      (0 to 2).foreach(_ => evaluation.withArray("seeds").addObject().put("passed", passed))
      evaluation
    }
    val (right, wrong) = (source("minBy"), source("maxBy"))
    val records        = List(
      write("base-simulate--circle-bug-maxby--r01", right, Some(fenced(wrong))),
      write("base-simulate--circle-bug-maxby--r02", right, None, "limit"),
      write("base-simulate--circle-bug-maxby--r03", right, Some("Nothing needed changing.")),
      write("base-simulate--circle-bug-maxby--r04", right, Some(right.replace("\n\n", "\n") + "\n\nDone.")),
      write("base-compile--circle-bug-maxby--r01", wrong, Some(fenced(right))),
      write("base-compile--circle-control--r01", right, Some(fenced(right)))
    )
    val before = records.map(Files.readString)

    val copies = Delivery.copy(dir)
    val judged = records.map { file =>
      val copy = json.readTree(copies.resolve(file.getFileName).toFile).asInstanceOf[ObjectNode]
      val kept = copy.has("evaluation")
      if (!kept) copy.set[ObjectNode]("evaluation", judge(copy.path("finalProgram").asText("")))
      Files.writeString(copies.resolve(file.getFileName), json.writeValueAsString(copy))
      kept
    }
    // Only the programs that did not change keep the evaluation of the matrix
    assert(judged == List(false, false, false, true, false, true))
    assert(
      Delivery.compare(dir) == List(
        "task,cell,runs,same,different,noProgram,noAnswer,checkedPassed,deliveredPassed,lost,gained",
        "circle-bug-maxby,base-compile,1,0,1,0,0,0,1,0,1", "circle-bug-maxby,base-simulate,4,1,1,1,1,4,1,3,0",
        "circle-control,base-compile,1,1,0,0,0,1,1,0,0", "bugs,base-compile,1,0,1,0,0,0,1,0,1",
        "bugs,base-simulate,4,1,1,1,1,4,1,3,0", "all,base-compile,2,1,1,0,0,1,2,0,1",
        "all,base-simulate,4,1,1,1,1,4,1,3,0"
      )
    )
    assert(records.map(Files.readString) == before)
    assert(!Files.exists(dir.resolve("summary.csv")))
  }

}
