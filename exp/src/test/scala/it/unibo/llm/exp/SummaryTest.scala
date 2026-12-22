package it.unibo.llm.exp

import java.nio.file.Files
import java.nio.file.Path
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class SummaryTest {

  @Rule def temporary: TemporaryFolder = folder

  private val folder = new TemporaryFolder()

  @Test def judgedRunsAndAdditionalCosts(): Unit = {
    val dir    = folder.newFolder().toPath
    val record =
      """{"task":"circle-control","model":"test","maxRoundTrips":20,"pieces":[],"condition":"none","outcome":"limit","modelRequests":2,"retries":0,"compileCalls":0,"simulateCalls":0,"inputTokens":10,"outputTokens":3,"durationSeconds":2.5,"evaluation":{"passed":true},"dirty":true}"""
    Files.writeString(dir.resolve("bare-none--circle-control--r01.json"), record)
    List("errors", "pilot").foreach { group =>
      Files.createDirectory(dir.resolve(group))
      Files.writeString(dir.resolve(group).resolve("trial.json"), record)
    }
    val rows = Summary.write(dir)
    val csv  = Files.readString(dir.resolve("summary.csv"))
    assert(
      csv.linesIterator.drop(1).toList == List("circle-control", "all").map(task =>
        s"$task,bare-none,1,1,1,0,1,0,1,2,0,0,10,3,2,10,3,2.5,,,1"
      )
    )
    assert(List("success.png", "cost.png").forall(name => Files.size(dir.resolve(name)) > 0))
    def report() = Report.write(dir, dir.toString, 1, 1, List("circle-control"), List("bare-none"), rows)
    report()
    val readme  = dir.resolve("README.md")
    val content = Files.readString(readme)
    assert(content.contains("20.7%–100.0%"))
    assert(content.contains("| Total | 3 | 6 | 30 | 9 | 7.5 |"))
    assert(content.contains("unrecorded") && content.contains("dirty worktree"))
    Files.writeString(readme, "Edited after the run")
    report()
    assert(Files.readString(readme) == "Edited after the run")
  }

  @Test def multiTaskOlaussonAggregateAndCleanWarnings(): Unit = {
    val dir                                                                                             = folder.newFolder().toPath
    def record(task: String, condition: String, passed: Boolean, requests: Int, commit: String): String =
      s"""{"task":"$task","model":"gemini-3.5-flash-lite","maxRoundTrips":20,"pieces":["goal"],"condition":"$condition","commit":"$commit","dirty":false,"outcome":"answered","modelRequests":$requests,"retries":0,"compileCalls":0,"simulateCalls":0,"inputTokens":100,"outputTokens":20,"durationSeconds":1.5,"evaluation":{"passed":$passed,"commit":"$commit","dirty":false,"criterion":{"seeds":3}}}"""

    Files.writeString(
      dir.resolve("base-none--circle-control--r01.json"),
      record("circle-control", "none", true, 1, "aaa")
    )
    Files.writeString(
      dir.resolve("base-none--circle-control--r02.json"),
      record("circle-control", "none", false, 1, "aaa")
    )
    Files.writeString(
      dir.resolve("base-full--circle-control--r01.json"),
      record("circle-control", "full", true, 3, "aaa")
    )
    Files.writeString(
      dir.resolve("base-none--circle-bug-half--r01.json"),
      record("circle-bug-half", "none", false, 1, "bbb")
    )
    Files.writeString(
      dir.resolve("base-full--circle-bug-half--r01.json"),
      record("circle-bug-half", "full", true, 2, "aaa")
    )

    val rows = Summary.write(dir)
    val csv  = Files.readString(dir.resolve("summary.csv")).linesIterator.toList
    // circle-control base-none has p = 0.5 and base-full has N = 3 => 1 - 0.5^3 = 0.875
    assert(csv.contains("circle-control,base-none,2,1,0.5,2,0,0,0,1,0,0,100,20,2,200,40,1.5,3,0.875,2"))
    assert(csv.contains("all,base-none,3,1,0.333,3,0,0,0,1,0,0,100,20,3,300,60,1.5,,,3"))

    Report.write(
      dir,
      "runs/test",
      1,
      2,
      List("circle-control", "circle-bug-half"),
      List("base-none", "base-full"),
      rows
    )
    val content = Files.readString(dir.resolve("README.md"))
    assert(content.contains("multiple commits"))
    assert(!content.contains("dirty worktree"))
    assert(content.contains("| all | base-none | 1/3 | 33.3% |"))
    assert(content.contains("| all | base-full | 2/2 | 100.0% |"))
    assert(content.contains("](success.png)") && content.contains("](cost.png)"))
    assert(!content.contains("\n\n\n"))

    val cleanDir = folder.newFolder().toPath
    Files.writeString(
      cleanDir.resolve("base-none--circle-control--r01.json"),
      record("circle-control", "none", true, 1, "aaa")
    )
    val cleanRows = Summary.write(cleanDir)
    Report.write(cleanDir, "runs/clean", 1, 1, List("circle-control"), List("base-none"), cleanRows)
    val cleanContent = Files.readString(cleanDir.resolve("README.md"))
    assert(!cleanContent.contains("multiple commits") && !cleanContent.contains("dirty worktree"))
    assert(!cleanContent.contains("\n\n\n"))
  }

  @Test def runsBySeedsPassed(): Unit = {
    val dir                                       = folder.newFolder().toPath
    def write(run: Int, evaluation: String): Unit = Files.writeString(
      dir.resolve(s"base-none--circle-control--r0$run.json"),
      s"""{"task":"circle-control","model":"test","maxRoundTrips":20,"pieces":[],"condition":"none","outcome":"answered","modelRequests":1,"retries":0,"compileCalls":0,"simulateCalls":0,"inputTokens":10,"outputTokens":3,"durationSeconds":2.5,"evaluation":$evaluation}"""
    )
    def judged(seeds: Boolean*): String =
      s"""{"passed":${seeds.forall(identity)},"reason":null,"seeds":[${seeds
          .map(passed => s"""{"passed":$passed}""")
          .mkString(",")}]}"""
    write(1, judged(true, true, true))
    write(2, judged(false, true, true))
    write(3, judged(false, false, false))
    write(4, judged(true, true, true))
    // The seeds before a simulation error keep their verdict, but the program is not judged
    write(5, """{"passed":false,"reason":"seed 1: Simulation error","seeds":[{"passed":true}]}""")
    write(6, """{"passed":false,"reason":"no final program","seeds":[]}""")
    Report.write(dir, "runs/test", 6, 1, List("circle-control"), List("base-none"), Summary.write(dir))
    val csv = Files.readString(dir.resolve("summary.csv")).linesIterator.toList
    assert(csv.head.endsWith(",olaussonPassAtN,seeds0of3,seeds1of3,seeds2of3,seeds3of3,notJudged"))
    assert(csv.tail.forall(_.endsWith(",1,0,1,2,2")))
    val content = Files.readString(dir.resolve("README.md"))
    assert(content.contains("| Task | Cell | 0/3 | 1/3 | 2/3 | 3/3 | Not judged |"))
    assert(
      content.contains(
        "| --- | --- | ---: | ---: | ---: | ---: | ---: |\n| circle-control | base-none | 1 | 0 | 1 | 2 | 2 |"
      )
    )
    // Only the programs that pass on every seed are passed runs
    assert(content.contains("| circle-control | base-none | 2/6 |"))
  }

  @Test def noRecordsNoPlots(): Unit = {
    val dir = folder.newFolder().toPath
    assert(Summary.write(dir).isEmpty)
    assert(Files.readString(dir.resolve("summary.csv")).linesIterator.size == 1)
    assert(!Files.exists(dir.resolve("success.png")) && !Files.exists(dir.resolve("cost.png")))
  }

}
