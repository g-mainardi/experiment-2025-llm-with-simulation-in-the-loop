package it.unibo.llm.mcp.server

object ServerMain {

  /** Listens on the port given as the only argument, 8080 by default. */
  def main(args: Array[String]): Unit =
    new ScafiMcpServer().initialize(args.headOption.fold(8080)(_.toInt))

}
