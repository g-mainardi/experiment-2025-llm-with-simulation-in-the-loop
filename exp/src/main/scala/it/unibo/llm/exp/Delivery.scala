package it.unibo.llm.exp

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import it.unibo.llm.agent.RunRecord

import java.nio.file.Files
import java.nio.file.Path
import scala.jdk.CollectionConverters.*

/** Judges the program each run delivers in its answer, next to the one the matrix judges: the last simulated, or the
  * last compiled if the run never simulated. The two can differ, because the model writes the program again in the
  * answer. It is a second measure: it works on copies in `<dir>/delivery/`, and the records, their evaluations and
  * `summary.csv` stay as they are.
  *
  * Usage: `./mill exp.delivery <dir>`, on a directory whose records are already evaluated. No model requests.
  */
object Delivery {

  private val json = new ObjectMapper()

  /** What the answer of a run holds, compared with the program the matrix judged. */
  enum Content(val column: String) {

    case Same extends Content("same")

    case Different extends Content("different")

    case NoProgram extends Content("noProgram")

    case NoAnswer extends Content("noAnswer")

  }

  /** The program in an answer: the code block the agent picks for the runs without tools or, if the answer has none,
    * the source written without fences, from its `package` line to the last closing brace that starts a line.
    */
  def program(answer: String): Option[String] = RunRecord.lastCodeBlock(answer).orElse {
    val lines = answer.linesIterator.toVector
    val start = lines.indexWhere(_.startsWith("package "))
    val end   = lines.lastIndexWhere(_.stripTrailing == "}")
    Option.when(start >= 0 && end > start)(lines.slice(start, end + 1).mkString("\n"))
  }

  private def text(record: JsonNode, field: String): Option[String] =
    Option(record.get(field)).filterNot(_.isNull).map(_.asText())

  // Blank lines and trailing spaces don't make another program, indentation can
  private def code(program: String): List[String] =
    program.linesIterator.map(_.stripTrailing).filter(_.nonEmpty).toList

  def content(record: JsonNode): Content = text(record, "answer").fold(Content.NoAnswer) { answer =>
    program(answer).fold(Content.NoProgram) { delivered =>
      if (text(record, "finalProgram").map(code).contains(code(delivered))) Content.Same else Content.Different
    }
  }

  /** Copies the records to `dir/delivery` with the delivered program as `finalProgram`, null if there is none. The copy
    * keeps the evaluation only when the program is the same, so `Evaluate` judges all the others.
    */
  def copy(dir: Path): Path = {
    val out = dir.resolve("delivery")
    Files.createDirectories(out.resolve("logs"))
    Summary.read(dir, "*--*.json").foreach { case (path, record) =>
      val copied = record.deepCopy[ObjectNode]()
      if (content(record) != Content.Same) {
        copied.put("finalProgram", text(record, "answer").flatMap(program).orNull)
        copied.remove("evaluation")
      }
      json.writerWithDefaultPrettyPrinter().writeValue(out.resolve(path.getFileName).toFile, copied)
    }
    out
  }

  private case class Run(
      name: String,
      task: String,
      cell: String,
      content: Content,
      checked: JsonNode,
      delivered: JsonNode
  ) {

    private def passed(evaluation: JsonNode) = evaluation.required("passed").booleanValue()

    val checkedPassed = passed(checked)

    val deliveredPassed = passed(delivered)

    private def verdict(evaluation: JsonNode): String = {
      val seeds = evaluation.path("seeds").elements().asScala.toList
      s"${if (passed(evaluation)) "passed" else "failed"} (${seeds.count(passed)}/${seeds.size} seeds)"
    }

    override def toString: String =
      s"$name: ${content.column}, checked ${verdict(checked)}, delivered ${verdict(delivered)}"

  }

  /** Writes `delivery/delivery.csv`, one row per task and cell plus the totals over the tasks that start from a bug and
    * over all of them, and prints it with the runs whose answer does not hold the judged program.
    */
  def compare(dir: Path): List[String] = {
    val out  = dir.resolve("delivery")
    val runs = Summary.read(dir, "*--*.json").map { case (path, record) =>
      val file = path.getFileName.toString
      val copy = json.readTree(out.resolve(file).toFile)
      Run(
        file.stripSuffix(".json"),
        record.required("task").asText(),
        file.split("--", 2).head,
        content(record),
        record.required("evaluation"),
        copy.required("evaluation")
      )
    }
    val names = runs.map(_.cell).distinct
    val cells =
      Summary.historicalOrder.filter(names.contains) ++ names.filterNot(Summary.historicalOrder.contains).sorted
    val groups = runs.map(_.task).distinct.sorted.map(task => task -> runs.filter(_.task == task)) ++
      List("bugs" -> runs.filter(_.task.contains("-bug-")), "all" -> runs)
    val rows = for {
      (group, members) <- groups
      cell             <- cells
      selected          = members.filter(_.cell == cell)
      if selected.nonEmpty
    } yield {
      val counts = Content.values.toList.map(c => selected.count(_.content == c))
      (List(group, cell, selected.size) ++ counts ++ List(
        selected.count(_.checkedPassed),
        selected.count(_.deliveredPassed),
        selected.count(run => run.checkedPassed && !run.deliveredPassed),
        selected.count(run => !run.checkedPassed && run.deliveredPassed)
      )).mkString(",")
    }
    val header =
      s"task,cell,runs,${Content.values.map(_.column).mkString(",")},checkedPassed,deliveredPassed,lost,gained"
    val csv = header :: rows
    Files.writeString(out.resolve("delivery.csv"), csv.mkString("", "\r\n", "\r\n"))
    csv.foreach(println)
    runs.filter(_.content != Content.Same).foreach(println)
    csv
  }

  def main(args: Array[String]): Unit = {
    val Array(classpath, directory) = args: @unchecked
    val dir                         = Path.of(directory).toAbsolutePath.normalize()
    val out                         = copy(dir)
    println(s"Judging the programs of the answers in $out")
    require(Matrix.evaluate(classpath, out) == 0, s"Evaluation failed, see ${out.resolve("logs/evaluate.log")}")
    compare(dir)
  }

}
