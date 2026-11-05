package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

case class prf_sync_impl(
  prf_id_width: Int,
  hart_id: Int = 0
)(implicit p: Parameters) extends ExtModule(
  Map(
    "prf_id_width" -> prf_id_width,
    "hart_id" -> hart_id
  )
) {
  val io = IO(new Bundle {
    val clock = Input(Clock())
    val reset = Input(Reset())
    val prf_valids = Input(UInt((1 << prf_id_width).W))
    val prf_values = Input(UInt(((1 << prf_id_width) * 64).W))
  })
  addPath("/home/ljk/Arch/ChiselLab/MyCPU/src/main/resources/vsrc/apis/prf_sync_impl.sv")
}

class PRFSyncAPI(implicit p: Parameters) extends Module {
  val io = IO(new Bundle {
    val prfTable = Input(Vec(1 << p(PREG_WIDTH), new PRFEntry))
  })

  val impl = Module(new prf_sync_impl(p(PREG_WIDTH)))
  impl.io.clock := clock
  impl.io.reset := reset
  impl.io.prf_valids := VecInit((0 until io.prfTable.length).map(i => 
    io.prfTable(i).valid
  )).asUInt
  impl.io.prf_values := VecInit((0 until io.prfTable.length).map(i =>
    io.prfTable(i).value  
  )).asUInt
}