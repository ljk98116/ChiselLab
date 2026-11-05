package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

case class csr_sync_impl(
  csr_id_width: Int,
  hart_id: Int = 0
)(implicit p: Parameters) extends ExtModule(
  Map(
    "csr_id_width" -> csr_id_width,
    "hart_id" -> hart_id
  )
) {
  val io = IO(new Bundle {
    val clock = Input(Clock())
    val reset = Input(Reset())
    val csr_valids = Input(UInt((1 << csr_id_width).W))
    val csr_values = Input(UInt(((1 << csr_id_width) * 64).W))
  })
  addPath("/home/ljk/Arch/ChiselLab/MyCPU/src/main/resources/vsrc/apis/csr_sync_impl.sv")
}

class CSRSyncAPI(implicit p: Parameters) extends Module {
  val io = IO(new Bundle {
    val csrTable = Input(Vec(1 << p(CSR_ID_WIDTH), new CSREntry))
  })

  val impl = Module(new csr_sync_impl(p(CSR_ID_WIDTH)))
  impl.io.clock := clock
  impl.io.reset := reset
  impl.io.csr_valids := VecInit((0 until io.csrTable.length).map(i => 
    io.csrTable(i).valid
  )).asUInt
  impl.io.csr_values := VecInit((0 until io.csrTable.length).map(i =>
    io.csrTable(i).value  
  )).asUInt
  
}