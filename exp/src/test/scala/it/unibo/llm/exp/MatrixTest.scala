package it.unibo.llm.exp

import it.unibo.llm.agent.Tasks

import org.junit.Test

import scala.collection.mutable

class MatrixTest {

  // A run that succeeds is started once, a failed one only in the passes after it, and an empty pass starts nothing
  @Test def laterPassesRetryOnlyMissingRuns(): Unit = {
    val started = mutable.ListBuffer.empty[(Int, String)]
    val done    = mutable.Set.empty[String]
    Matrix.passes(() => List("a", "b", "c").filterNot(done)) { (pass, todo) =>
      started ++= todo.map(pass -> _)
      done    ++= todo.filter(run => run != "c" || pass > 1)
    }
    assert(started.toList == List(1 -> "a", 1 -> "b", 1 -> "c", 2 -> "c"), started)
  }

  // base-simulate against base-full measures the missing compile_code only if the model reads the same prompt, and the
  // prompt must not name a tool the model doesn't have
  @Test def simulatePromptIsTheFullOneAndNamesNoCompiler(): Unit = {
    val List(simulate, full) = List("base-simulate", "base-full").map(Matrix.cell)
    Tasks.all.foreach { task =>
      val prompt = task.fullPrompt(simulate.pieces, simulate.condition)
      assert(prompt == task.fullPrompt(full.pieces, full.condition), task.id)
      assert(prompt.contains("simulate_code") && !prompt.contains("compile_code"), task.id)
    }
  }

}
