package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

case class csr_write_api_impl(
  csr_id_width: Int,
  hart_id: Int = 0
)(implicit p: Parameters) extends ExtModule(
  Map(
    "data_width" -> p(DATA_WIDTH),
    "csr_id_width" -> csr_id_width,
    "hart_id" -> hart_id
  )
) {
  val io = IO(new Bundle {
    val clock = Input(Clock())
    val reset = Input(Reset())
    val en = Input(UInt(1.W))
    val csr_id = Input(UInt(csr_id_width.W))
    val csr_value = Input(UInt(p(DATA_WIDTH).W))
  })
  addPath("/home/ljk/Arch/ChiselLab/MyCPU/src/main/resources/vsrc/apis/csr_write_api_impl.sv")
}

class CSRWriteAPI(implicit p: Parameters) extends Module {
  val io = IO(new Bundle {
    val en = Input(Bool())
    val csr_id = Input(UInt(p(CSR_ID_WIDTH).W))
    val csr_value = Input(UInt(p(DATA_WIDTH).W))
  })

  val impl = Module(new csr_write_api_impl(p(CSR_ID_WIDTH)))
  impl.io.clock := clock
  impl.io.reset := reset
  impl.io.en := io.en.asUInt
  impl.io.csr_id := io.csr_id
  impl.io.csr_value := io.csr_value
}