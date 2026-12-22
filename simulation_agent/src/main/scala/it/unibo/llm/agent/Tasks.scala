package it.unibo.llm.agent

import scala.io.Source
import scala.util.Using

/** What the final formation should look like, for checking the agent's result. */
enum Target {

  case Circle(radius: Double)

}

/** A task for the agent: the prompt piece with its goal (what the `goal` piece stands for), the program it starts from
  * (in `resources/tasks/<id>.scala.txt`) and the target formation. The description is for the people who launch the
  * runs: it says what is wrong with the program, so it never goes in the prompt.
  */
final case class Task(id: String, description: String, goal: String, startingProgram: Option[String], target: Target) {

  /** The prompt sent to the model: the given pieces, one paragraph each, then the starting program after a line that
    * introduces it. With pieces it doesn't depend on the condition. Without pieces and with simulation it is the
    * original prompt of the upstream repository, whose line asks to simulate the program.
    */
  def fullPrompt(pieces: List[String], condition: String): String = {
    val line =
      if (pieces.isEmpty && Set("simulate", "full")(condition)) "Run the simulation of this:"
      else "Here is the program:"
    (pieces.map(name => Tasks.piece(if (name == Tasks.Goal) goal else name)) :::
      startingProgram.toList.map(program => s"$line\n$program")).mkString("\n\n")
  }

}

object Tasks {

  /** Feedback the model gets: no tools, `compile_code` only, `simulate_code` only with the plot, or both tools. */
  val Conditions: List[String] = List("none", "compile", "simulate", "full")

  /** The piece that stands for the task's goal, so the same pieces fit every task. */
  val Goal = "goal"

  /** No pieces: the original prompt, which asks only to simulate the program. */
  val DefaultPieces: List[String] = Nil

  // Same goal for the correct program and the broken ones: the prompt must not tell them apart
  val all: List[Task] = List(
    "circle-control" ->
      "Starts from the correct program: nothing has to change. It shows whether the model recognizes that or breaks it.",
    "circle-bug-half" ->
      "Starts from a program that spreads the followers over half a turn instead of a full one, so they crowd on one side of the leader.",
    "circle-bug-maxby" ->
      "Starts from a program that gives each place on the circle to the farthest free robot instead of the nearest.",
    "circle-bug-absolute" ->
      "Starts from a program that leaves out the vector from each robot to the leader, so the robots spread out and never settle."
  ).map { (id, description) =>
    Task(id, description, "circle-goal", Some(resource(s"tasks/$id.scala.txt").get), Target.Circle(0.6))
  }

  def byId(id: String): Option[Task] = all.find(_.id == id)

  def pieceExists(name: String): Boolean = name == Goal || resource(s"prompts/$name.txt").isDefined

  /** The text of `resources/prompts/<name>.txt`. */
  def piece(name: String): String = resource(s"prompts/$name.txt").get.trim

  private def resource(path: String): Option[String] =
    Option(getClass.getResourceAsStream(s"/$path")).map(stream =>
      Using.resource(Source.fromInputStream(stream))(_.mkString)
    )

}
