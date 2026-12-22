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

  // The cells measure the feedback only if the tools are all that changes, and a prompt shared by all the conditions
  // must not name a tool that some of them don't give
  @Test def baseCellsShareOnePromptThatNamesNoTool(): Unit =
    Tasks.all.foreach { task =>
      val prompts = Tasks.Conditions.map { condition =>
        val cell = Matrix.cell(s"base-$condition")
        task.fullPrompt(cell.pieces, cell.condition)
      }
      assert(prompts.distinct.size == 1, task.id)
      assert(List("compile_code", "simulate_code").forall(!prompts.head.contains(_)), task.id)
    }

  @Test def bareFullIsTheOriginalPrompt(): Unit = {
    val cell = Matrix.cell("bare-full")
    Tasks.all.foreach { task =>
      val prompt = task.fullPrompt(cell.pieces, cell.condition)
      assert(prompt == s"Run the simulation of this:\n${task.startingProgram.get}", task.id)
    }
  }

}
