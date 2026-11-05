package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

case class rat_commit_sync_impl(
  areg_id_width: Int, 
  preg_id_width: Int,
  hart_id: Int = 0
)(implicit p: Parameters) extends ExtModule(
  Map(
    "areg_id_width" -> areg_id_width, 
    "preg_id_width" -> preg_id_width,
    "hart_id" -> hart_id
  )
) {
  val io = IO(new Bundle {
    val clock = Input(Clock())
    val reset = Input(Reset())
    val rat_commit_valids = Input(UInt((1 << areg_id_width).W))
    val rat_commit_values = Input(UInt(((1 << areg_id_width) * preg_id_width).W))
  })
  addPath("/home/ljk/Arch/ChiselLab/MyCPU/src/main/resources/vsrc/apis/rat_commit_sync_impl.sv")
}

class RATCommitSyncAPI(implicit p: Parameters) extends Module {
  val io = IO(new Bundle {
    val ratCommitTable = Input(Vec(1 << p(AREG_WIDTH), new RATCommitEntry))
  })

  val impl = Module(new rat_commit_sync_impl(p(AREG_WIDTH), p(PREG_WIDTH)))
  impl.io.clock := clock
  impl.io.reset := reset
  impl.io.rat_commit_valids := VecInit((0 until io.ratCommitTable.length).map(i => 
    io.ratCommitTable(i).valid
  )).asUInt
  impl.io.rat_commit_values := VecInit((0 until io.ratCommitTable.length).map(i =>
    io.ratCommitTable(i).preg  
  )).asUInt
  
}