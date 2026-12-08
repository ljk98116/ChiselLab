package MyCPU.io

import chisel3._
import chisel3.util._

import MyCPU.config._
import org.chipsalliance.cde.config._

class CSREntry(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val value = UInt(p(DATA_WIDTH).W)
}

class CSRReadReq(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val csr_id = UInt(12.W)
}

class CSRWriteReq(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val csr_id = UInt(12.W)
  val value = UInt(p(DATA_WIDTH).W)
}

object CSRID {
  val stvec = "h105".U

  val satp = "h180".U

  val mstatus = "h300".U

  val medeleg = "h302".U
  val mideleg = "h303".U
  val mie = "h304".U
  val mtvec = "h305".U

  val mepc = "h341".U
  val mcause = "h342".U

  val pmpcfg0 = "h3a0".U
  
  val pmpaddr0 = "h3b0".U

  val mnstatus = "h744".U

  val mhartid = "hf14".U

}