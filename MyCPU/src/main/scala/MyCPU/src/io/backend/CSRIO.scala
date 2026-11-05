package MyCPU.io

import chisel3._
import chisel3.util._

import MyCPU.config._
import org.chipsalliance.cde.config._

class CSREntry(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val value = UInt(p(DATA_WIDTH).W)
}