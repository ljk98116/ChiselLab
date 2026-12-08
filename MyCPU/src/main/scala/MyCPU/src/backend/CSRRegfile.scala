package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class CSRRegfile(implicit p: Parameters) extends Module {
  assert(p(SYS_ALU_NUM) == 1, "unsupported SYS_ALU_NUM")
  val io = IO(new Bundle {
    val csr_read_reqs = Input(Vec(p(SYS_ALU_NUM), new CSRReadReq))
    val csr_read_resps = Output(Vec(p(SYS_ALU_NUM), new CSREntry))
    val csr_write_reqs = Input(Vec(p(SYS_ALU_NUM), new CSRWriteReq))
  })

  val stvec = RegInit(0.U(p(DATA_WIDTH).W)) // 0x105

  val satp = RegInit(0.U(p(DATA_WIDTH).W)) // 0x180
    
  val mstatus = RegInit(0.U(p(DATA_WIDTH).W)) // 0x300

  val medeleg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x302
  val mideleg = RegInit(0.U(p(DATA_WIDTH).W)) // 0x303
  val mie = RegInit(0.U(p(DATA_WIDTH).W)) // 0x304
  val mtvec = RegInit(0.U(p(DATA_WIDTH).W)) // 0x305

  val mepc = RegInit(0.U(p(DATA_WIDTH).W)) // 0x341
  val mcause = RegInit(0.U(p(DATA_WIDTH).W)) // 0x342

  val pmpcfg0 = RegInit(0.U(p(DATA_WIDTH).W)) // 0x3a0

  val pmpaddr0 = RegInit(0.U(p(DATA_WIDTH).W)) // 0x3b0

  val mnstatus = RegInit(0.U(p(DATA_WIDTH).W)) // 0x744

  val mhartid = RegInit(0.U(p(DATA_WIDTH).W)) // 0xF14

  val write_api = Module(new CSRWriteAPI)
  
  write_api.io.en := io.csr_write_reqs(0).valid
  write_api.io.csr_id := io.csr_write_reqs(0).csr_id
  write_api.io.csr_value := io.csr_write_reqs(0).value

  for(i <- 0 until p(SYS_ALU_NUM)) {
    io.csr_read_resps(i).valid := io.csr_read_reqs(i).valid
    io.csr_read_resps(i).value := 0.U

    switch(io.csr_read_reqs(i).csr_id) {
      is(CSRID.stvec) {
        io.csr_read_resps(i).value := stvec
      }

      is(CSRID.satp) {
        io.csr_read_resps(i).value := satp
      }

      is(CSRID.mstatus) {
        io.csr_read_resps(i).value := mstatus
      }

      is(CSRID.medeleg) {
        io.csr_read_resps(i).value := medeleg
      }
      is(CSRID.mideleg) {
        io.csr_read_resps(i).value := mideleg
      }
      is(CSRID.mie) {
        io.csr_read_resps(i).value := mie
      }
      is(CSRID.mtvec) {
        io.csr_read_resps(i).value := mtvec
      }

      is(CSRID.mepc) {
        io.csr_read_resps(i).value := mepc
      }
      is(CSRID.mcause) {
        io.csr_read_resps(i).value := mcause
      }

      is(CSRID.pmpcfg0) {
        io.csr_read_resps(i).value := pmpcfg0
      }

      is(CSRID.pmpaddr0) {
        io.csr_read_resps(i).value := pmpaddr0
      }

      is(CSRID.mnstatus) {
        io.csr_read_resps(i).value := mnstatus
      }

      is(CSRID.mhartid) {
        io.csr_read_resps(i).value := mhartid
      }                        
    }
  }

  when(io.csr_write_reqs(0).valid) {
    switch(io.csr_write_reqs(0).csr_id) {
      is(CSRID.stvec) {
        stvec := io.csr_write_reqs(0).value
      }

      is(CSRID.satp) {
        satp := io.csr_write_reqs(0).value
      }

      is(CSRID.mstatus) {
        mstatus := io.csr_write_reqs(0).value
      }

      is(CSRID.medeleg) {
        medeleg := io.csr_write_reqs(0).value
      }
      is(CSRID.mideleg) {
        mideleg := io.csr_write_reqs(0).value
      }
      is(CSRID.mie) {
        mie := io.csr_write_reqs(0).value
      }
      is(CSRID.mtvec) {
        mtvec := io.csr_write_reqs(0).value
      }

      is(CSRID.mepc) {
        mepc := io.csr_write_reqs(0).value
      }
      is(CSRID.mcause) {
        mcause := io.csr_write_reqs(0).value
      }

      is(CSRID.pmpcfg0) {
        pmpcfg0 := io.csr_write_reqs(0).value
      }

      is(CSRID.pmpaddr0) {
        pmpaddr0 := io.csr_write_reqs(0).value
      }

      is(CSRID.mnstatus) {
        mnstatus := io.csr_write_reqs(0).value
      }

      is(CSRID.mhartid) {
        mhartid := io.csr_write_reqs(0).value
      }       
    }
  }
}