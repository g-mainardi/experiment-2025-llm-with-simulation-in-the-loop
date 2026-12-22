package it.unibo.alchemist.action

import it.unibo.alchemist.model.Node
import it.unibo.alchemist.model.Capability

object DirectionalRobotProperty {

  val DefaultWheelBase: Double = 0.5 // meters

  val ZeroVelocity: Double = 0.0

}

class DirectionalRobotProperty[T](
    node: Node[T],
    initialAngle: Double = 0.0,
    val wheelBase: Double = DirectionalRobotProperty.DefaultWheelBase
) extends Capability[T] {

  import DirectionalRobotProperty._

  private val TwoWheels = 2.0

  private var wheels = (left = ZeroVelocity, right = ZeroVelocity)

  private var heading = direction(initialAngle)

  override def getNode: Node[T] = node

  override def cloneOnNewNode(node: Node[T]): Capability[T] =
    new DirectionalRobotProperty[T](node, getAngle, wheelBase)

  def orientation: (Double, Double) = heading

  def getAngle: Double = math.atan2(heading._2, heading._1)

  private def direction(angle: Double): (Double, Double) = (math.cos(angle), math.sin(angle))

  private def normalized(vector: (Double, Double)): (Double, Double) = {
    val (x, y)    = vector
    val magnitude = math.sqrt(x * x + y * y)
    if (magnitude > 0) (x / magnitude, y / magnitude) else vector
  }

  def spinBy(angle: Double): Unit = heading = normalized(direction(getAngle + angle))

  def setWheelVelocities(left: Double, right: Double): Unit = wheels = (left = left, right = right)

  def getLeftWheelVelocity: Double = wheels.left

  def getRightWheelVelocity: Double = wheels.right

  def getLinearVelocity: Double = (wheels.left + wheels.right) / TwoWheels

  def getAngularVelocity: Double = (wheels.right - wheels.left) / wheelBase

  def updateOrientation(deltaTime: Double): Unit = {
    val angularVelocity = getAngularVelocity
    spinBy(angularVelocity * deltaTime)
  }

  def predictOrientation(deltaTime: Double): (Double, Double) = {
    val angularVelocity = getAngularVelocity
    direction(getAngle + angularVelocity * deltaTime)
  }

}
