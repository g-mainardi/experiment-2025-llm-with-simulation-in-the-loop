package it.unibo.llm.mcp.server

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import scala.annotation.tailrec
import scala.jdk.StreamConverters._
import scala.sys.process._
import scala.util.Try
import scala.util.Using
import scala.util.control.NonFatal

/** Judges the final program of each agent run record with `FormationOracle` and writes the result in the record as
  * `evaluation`. The program is simulated in the oracle's scenario with the record's target (a circle and its radius,
  * or a slot shape and its spacing), whatever `parameters` the agent chose.
  *
  * Usage: `./mill mcp_server.runMain it.unibo.llm.mcp.server.Evaluate <runs dir> [--force] [--threads=n]` (absolute
  * path). `--force` evaluates again the records that already have an evaluation, e.g. after a threshold change.
  *
  * The seeds of all the programs run in parallel on `--threads` threads (default: half the logical cores; on a
  * 20-thread laptop 10 threads were as fast as 20, with half the CPU and memory). Each simulation has its own compiled
  * package, export dir and `ResourceLoader` (one per thread), and a seed gives the same run whatever runs alongside it:
  * the evaluations come out identical to sequential ones. Records with the same program and target share one
  * evaluation, simulated once; without `--force`, a program already judged in another record of the dir is not
  * simulated again.
  */
object Evaluate {

  private val json = JsonMapper.builder().build()

  // The code that judges, as in the agent's RunRecord (the two modules don't depend on each other): the commit checked
  // out in the worktree and whether it has changes git doesn't ignore, None outside a git checkout
  private val (commit, dirty) = {
    def git(args: String*): Option[String] = Try(("git" +: args).!!(ProcessLogger(_ => ())).trim).toOption
    git("rev-parse", "HEAD").zip(git("status", "--porcelain").map(_.nonEmpty)).unzip
  }

  private val defaultRadius = utils.ScafiTestUtils.variables("radius").getDefault.toString.toDouble

  private[server] type Run = Future[Either[List[String], ObjectNode]]

  private enum Target {

    case Circle(radius: Double)

    case Slots(shape: String, spacing: Double)

    case Unsupported(shape: String, size: Double)

  }

  /** All an evaluation depends on: records with the same key get the same evaluation. */
  final private case class Key(program: Option[String], target: Target)

  private[server] def parseArgs(args: Array[String]): Option[(Path, Boolean, Option[Int])] = {
    val (flags, positional) = args.toList.partition(_.startsWith("--"))
    val force               = flags.contains("--force")
    val threadArgs          = flags.collect { case s"--threads=$n" => n.toIntOption.filter(_ > 0) }
    val valid               =
      flags.forall(f => f == "--force" || f.startsWith("--threads=")) && threadArgs.forall(_.isDefined)
    positional match {
      case List(dir) if valid && Files.isDirectory(Path.of(dir)) =>
        Some((Path.of(dir), force, threadArgs.headOption.flatten))
      case _ => None
    }
  }

  def main(args: Array[String]): Unit = {
    val (dir, force, threads) = parseArgs(args).getOrElse {
      System.err.println("Usage: Evaluate <absolute path of the runs dir> [--force] [--threads=n]")
      sys.exit(2)
    }
    val files           = Using.resource(Files.list(dir))(_.toScala(List)).filter(_.toString.endsWith(".json")).sorted
    val records         = files.map(file => file -> json.readTree(file.toFile).asInstanceOf[ObjectNode])
    val (done, pending) = records.partition { case (_, record) => record.has("evaluation") && !force }
    done.foreach { case (file, _) => println(s"${file.getFileName}: already evaluated") }

    // Evaluations already in the dir, made with the current criterion. Only complete ones: a reason can be a timeout,
    // which depends on the load
    val known = done.flatMap { case (file, record) =>
      val evaluation = record.get("evaluation")
      val key        = keyOf(record, file, quiet = true)
      val current    = header(key)
      val reusable   = Option(evaluation.get("reason")).exists(_.isNull) &&
        List("radius", "spacing", "criterion").forall(field => evaluation.get(field) == current.get(field))
      Option.when(reusable)(key -> (file, evaluation))
    }.toMap

    val start = System.nanoTime()
    val pool  =
      Executors.newFixedThreadPool(threads.getOrElse((Runtime.getRuntime.availableProcessors / 2).max(1)))
    try {
      // Every distinct program is submitted at once, so the pool stays busy while the records are written in order
      val keyed = pending.map { case (file, record) => (file, record, keyOf(record, file, quiet = false)) }
      val jobs  = keyed.map(_._3).distinct.filterNot(known.contains).map(key => key -> submit(key, pool)).toMap
      // The first record of each program in the dir: the next ones say they share its evaluation
      val firstFile = keyed.groupMapReduce(_._3)(_._1)((first, _) => first)
      keyed.foreach { case (file, record, key) =>
        val (evaluation, origin) = known.get(key) match {
          case Some((from, evaluation)) => (evaluation, Some(from))
          case None                     => (jobs(key)(), firstFile.get(key).filterNot(_ == file))
        }
        record.set("evaluation", evaluation.deepCopy())
        // Written aside and moved: an evaluation stopped halfway (the matrix runs it in a loop) never truncates a record
        val partial = file.resolveSibling(s"${file.getFileName}.partial")
        json.writerWithDefaultPrettyPrinter().writeValue(partial.toFile, record)
        Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        val same = origin.fold("")(from => s" [same program as ${from.getFileName}]")
        println(s"${file.getFileName}: ${summary(evaluation)}$same")
      }
      val seconds = (System.nanoTime() - start) / 1e9
      println(f"${pending.size} records evaluated, ${jobs.size} distinct programs simulated, in $seconds%.0f s")
    } finally pool.shutdownNow()
  }

  private def keyOf(record: JsonNode, file: Path, quiet: Boolean): Key = {
    val program = Option(record.get("finalProgram")).filterNot(_.isNull).map(_.asString())
    val target  = Option(record.get("target")).filterNot(_.isNull) match {
      case None =>
        if (!quiet) println(s"${file.getFileName}: no target in the record, using the scenario radius $defaultRadius")
        Target.Circle(defaultRadius)
      case Some(t) =>
        t.get("shape").asString() match {
          case "circle"                                            => Target.Circle(t.path("radius").asDouble(0))
          case shape if FormationOracle.SlotShapes.contains(shape) =>
            Target.Slots(shape, t.path("spacing").asDouble(0))
          case shape => Target.Unsupported(shape, t.path("spacing").asDouble(0))
        }
    }
    Key(program, target)
  }

  /** The fields that don't depend on the simulations, with a negative verdict and no seeds yet. */
  private def header(key: Key): ObjectNode = {
    val evaluation = json.createObjectNode()
    evaluation.put("passed", false)
    evaluation.putNull("reason")
    val (sizeField, size) = key.target match {
      case Target.Slots(_, spacing)    => ("spacing", spacing)
      case Target.Circle(radius)       => ("radius", radius)
      case Target.Unsupported(_, size) => ("radius", size)
    }
    evaluation.put(sizeField, size)
    evaluation.put("commit", commit.orNull)
    evaluation.put("dirty", dirty.map(Boolean.box).orNull)
    val criterion = evaluation.putObject("criterion")
    key.target match {
      case Target.Slots(_, spacing) =>
        criterion.put("maxHausdorff", FormationOracle.HausdorffTolerance * spacing)
      case Target.Circle(_) | Target.Unsupported(_, _) =>
        criterion.put("maxRmse", FormationOracle.RmseTolerance * size)
        criterion.put("maxAngularGap", FormationOracle.AngularTolerance)
    }
    criterion.put("minDistance", FormationOracle.DistanceTolerance * FormationOracle.collisionArea)
    // Distinguishes steady-state minDistance evaluations from earlier ones that measured it over the whole run
    criterion.put("minDistanceWindow", "steadyState")
    criterion.put("steadyState", FormationOracle.SteadyState)
    criterion.put("endTime", FormationOracle.EndTime)
    criterion.put("jitter", FormationOracle.Jitter)
    // Records judged on another number of seeds keep saying so, and their evaluations are not reused
    criterion.put("seeds", FormationOracle.Seeds.size)
    evaluation.putArray("seeds")
    evaluation
  }

  /** Starts the simulations of `key` on the pool. The returned function waits for them; it is computed once. */
  private def submit(key: Key, pool: ExecutorService): () => JsonNode = {
    val evaluation                                                            = header(key)
    def seeds(judge: Int => Either[List[String], ObjectNode]): () => JsonNode = {
      val runs = FormationOracle.Seeds.map { seed =>
        seed -> pool.submit(new Callable[Either[List[String], ObjectNode]] {
          override def call(): Either[List[String], ObjectNode] =
            try judge(seed)
            catch { case NonFatal(e) => Left(List(e.toString)) }
        })
      }
      () => collect(evaluation, runs)
    }
    val result: () => JsonNode = (key.target, key.program) match {
      case (Target.Unsupported(shape, _), _) =>
        () => evaluation.put("reason", s"unsupported target shape $shape")
      case (_, None) =>
        () => evaluation.put("reason", "no final program")
      case (Target.Circle(radius), Some(program)) =>
        seeds(seed => FormationOracle.evaluate(program, radius, seed).map(circleMetrics(seed, _)))
      case (Target.Slots(shape, spacing), Some(program)) =>
        seeds(seed => FormationOracle.evaluateSlots(program, shape, spacing, seed).map(slotMetrics(seed, _)))
    }
    lazy val once = result()
    () => once
  }

  /** The seeds in order, as if run one after the other. A compilation or simulation error is the same on every seed:
    * the first one is the reason, the seeds before it keep their metrics and the ones after it are dropped.
    */
  private[server] def collect(evaluation: ObjectNode, runs: List[(Int, Run)]): JsonNode = {
    val seeds = evaluation.withArray("seeds")
    @tailrec
    def step(remaining: List[(Int, Run)], allPassed: Boolean): JsonNode = remaining match {
      case Nil                 => evaluation.put("passed", allPassed)
      case (seed, run) :: rest =>
        run.get() match {
          case Right(metrics) =>
            seeds.add(metrics)
            step(rest, allPassed && metrics.get("passed").asBoolean())
          case Left(errors) =>
            rest.foreach(_._2.cancel(false))
            evaluation.put("reason", s"seed $seed: ${errors.mkString("\n")}")
        }
    }
    step(runs, allPassed = true)
  }

  private def circleMetrics(seed: Int, circle: FormationOracle.Circle): ObjectNode = {
    val node = json.createObjectNode()
    node.put("seed", seed)
    node.put("passed", circle.passed)
    node.put("meanRadius", circle.meanRadius)
    node.put("rmse", circle.rmse)
    node.put("angularGap", circle.angularGap)
    node.put("minDistance", circle.minDistance)
    circle.convergence.fold(node.putNull("convergence"))(node.put("convergence", _))
    node
  }

  private def slotMetrics(seed: Int, slots: FormationOracle.Slots): ObjectNode = {
    val node = json.createObjectNode()
    node.put("seed", seed)
    node.put("passed", slots.passed)
    node.put("hausdorff", slots.hausdorff)
    node.put("minDistance", slots.minDistance)
    slots.convergence.fold(node.putNull("convergence"))(node.put("convergence", _))
    node
  }

  private def summary(evaluation: JsonNode): String = {
    val seeds                                              = evaluation.get("seeds").valueStream().toScala(List)
    def worst(field: String, pick: List[Double] => Double) =
      if (seeds.isEmpty) "-" else f"${pick(seeds.map(_.get(field).asDouble()))}%.3f"
    val verdict = if (evaluation.get("passed").asBoolean()) "PASSED" else "failed"
    val reason  = Option(evaluation.get("reason")).filterNot(_.isNull).fold("")(r => s" (${r.asString()})")
    val shape   =
      if (evaluation.has("spacing")) s"Hausdorff ${worst("hausdorff", _.max)}"
      else s"RMSE ${worst("rmse", _.max)}, angular gap ${worst("angularGap", _.max)}"
    s"$verdict$reason; ${seeds.count(_.get("passed").asBoolean())}/${seeds.size} seeds passed, worst $shape, " +
      s"min distance ${worst("minDistance", _.min)}"
  }

}
