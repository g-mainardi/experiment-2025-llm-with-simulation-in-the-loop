package it.unibo.llm.exp

import org.nspl.*
import org.nspl.awtrenderer.*
import org.nspl.data.Row
import org.nspl.data.VectorRow

import java.nio.file.Path

/** Draws the rows of a summary, one point per task and cell: `success.png` with the 95% Wilson interval of each success
  * rate, and `cost.png` with the mean model requests, input tokens and output tokens per run.
  */
object Plots {

  private def panel(
      rows: List[Summary.Row],
      title: String,
      ylim: Option[(Double, Double)] = None,
      legend: Boolean = true
  )(
      value: Summary.Row => Double,
      interval: Summary.Row => Option[(Double, Double)] = _ => None
  ) = {
    val tasks  = rows.map(_.task).distinct
    val cells  = rows.map(_.cell).distinct
    val series = cells.zipWithIndex.map { (cell, c) =>
      val offset            = (c - (cells.size - 1) / 2.0) * 0.15
      val points: List[Row] = rows.filter(_.cell == cell).map { row =>
        val x = tasks.indexOf(row.task) + offset
        // Columns read by `point`: x, y, color, size, shape, top and bottom of the error bar
        interval(row).fold(VectorRow(x, value(row)))((lo, hi) => VectorRow(x, value(row), 0, 6, 0, hi, lo))
      }
      (
        dataSourceFromRows(points)(using identity),
        List(point(color = DiscreteColors(cells.size)(c), size = 6)),
        if (legend) InLegend(cell) else NotInLegend
      )
    }
    xyplot(series*)(
      par
        .main(title)
        .xnames(tasks.zipWithIndex.map((task, i) => i.toDouble -> task))
        .xNumTicks(0)
        .xLabelRotation(-0.5)
        .xlim(Some(-0.5 -> (tasks.size - 0.5)))
        .ylim(ylim.orElse(Some(0d -> rows.map(value).max * 1.1)))
    )
  }

  def write(dir: Path, rows: List[Summary.Row]): Unit = {
    val all                                                = Summary.withAll(rows)
    def mean(total: Summary.Row => Long)(row: Summary.Row) = total(row).toDouble / row.n
    val success                                            = panel(all, "Passed runs (95% Wilson interval)", Some(0d -> 1d))(
      row => row.passed.toDouble / row.n,
      row => Some(Report.wilson(row.passed, row.n))
    )
    val cost = sequence(
      List(
        panel(all, "Model requests per run", legend = false)(mean(_.totals.requests)),
        panel(all, "Input tokens per run (thousands)", legend = false)(row => mean(_.totals.input)(row) / 1000),
        panel(all, "Output tokens per run")(mean(_.totals.output))
      ),
      TableLayout(3)
    )
    pngToFile(dir.resolve("success.png").toFile, success.build, width = 1000)
    pngToFile(dir.resolve("cost.png").toFile, cost.build, width = 1800)
  }

}
