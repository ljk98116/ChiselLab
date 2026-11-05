package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

case class commit_api_impl(
  addr_width: Int, 
  areg_id_width: Int, 
  preg_id_width: Int,
  fetch_width: Int,
  hart_id: Int = 0
)(implicit p: Parameters) extends ExtModule(
  Map(
    "addr_width" -> addr_width, 
    "areg_id_width" -> areg_id_width, 
    "preg_id_width" -> preg_id_width,
    "fetch_width" -> fetch_width,
    "hart_id" -> hart_id
  )
) {
  val io = IO(new Bundle {
    val clock = Input(Clock())
    val reset = Input(Reset())
    val valids = Input(UInt(p(FETCH_WIDTH).W))
    val pcs = Input(UInt((p(FETCH_WIDTH) * p(ADDR_WIDTH)).W))
    val rds = Input(UInt((p(FETCH_WIDTH) * p(AREG_WIDTH)).W))
    val pds = Input(UInt((p(FETCH_WIDTH) * p(PREG_WIDTH)).W))
  })  
  addPath("/home/ljk/Arch/ChiselLab/MyCPU/src/main/resources/vsrc/apis/commit_api_impl.sv")
}

class CommitAPI(implicit p: Parameters) extends Module {
  val io = IO(new Bundle {
    val valids = Input(Vec(p(FETCH_WIDTH), Bool()))
    val pcs = Input(Vec(p(FETCH_WIDTH), UInt(p(ADDR_WIDTH).W)))
    val rds = Input(Vec(p(FETCH_WIDTH), UInt(p(AREG_WIDTH).W)))
    val pds = Input(Vec(p(FETCH_WIDTH), UInt(p(PREG_WIDTH).W))) 
  })

  val impl = Module(new commit_api_impl(
    p(ADDR_WIDTH), p(AREG_WIDTH), p(PREG_WIDTH), p(FETCH_WIDTH)
  ))
  impl.io.clock := clock
  impl.io.reset := reset
  impl.io.valids := io.valids.asUInt
  impl.io.pcs := io.pcs.asUInt
  impl.io.rds := io.rds.asUInt
  impl.io.pds := io.pds.asUInt
}

