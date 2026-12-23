package MyCPU.io

import chisel3._
import chisel3.util._

import MyCPU.config._
import org.chipsalliance.cde.config._

object TRAPID {
  val ecall = "h000".U
  val ebreak = "h001".U

  val sret = "h102".U
  val mret = "h302".U

  val wfi = "h105".U
}

object CSRID {
  val sstatus = "h100".U
  val sie = "h104".U
  val stvec = "h105".U
  val scounteren = "h106".U

  val senvcfg = "h10A".U
  val sscratch = "h140".U
  val sepc = "h141".U
  val scause = "h142".U
  val stval = "h143".U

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

  val scontext = "h5A8".U
  
  val mnstatus = "h744".U

  val mhartid = "hf14".U

}

object CAUSE_INTR_VAL {
  val SV_SW_INTR = "h1".U(63.W)
  val M_SW_INTR  = "h3".U(63.W)

  val SV_TM_INTR = "h5".U(63.W)
  val M_TM_INTR  = "h7".U(63.W)

  val SV_EX_INTR = "h9".U(63.W)
  val M_EX_INTR  = "hB".U(63.W)
}

// at most 256
object CAUSE_EXCEPTION_VAL {
  val InstAddrMisaligned  = "h00".U(63.W)
  val InstAccessFault     = "h01".U(63.W)
  val IllegalInst         = "h02".U(63.W)
  val BreakPoint          = "h03".U(63.W)
  val LoadAddrMisaligned  = "h04".U(63.W)
  val LoadAccessFault     = "h05".U(63.W)
  val StoreAddrMisaligned = "h06".U(63.W)
  val StoreAccessFault    = "h07".U(63.W)
  val EnvCallUMode        = "h08".U(63.W)
  val EnvCallSMode        = "h09".U(63.W)
  val EnvCallMMode        = "h0B".U(63.W)
  val InstPageFault       = "h0C".U(63.W)
  val LoadPageFault       = "h0D".U(63.W)
  val StorePageFault      = "h0F".U(63.W)

  val BranchPredErr       = "h10".U(63.W)
  val Normal              = "hFF".U(63.W)
}

// if equal with commit0 csr write inst's robloc[detail], then readable is marked true
class CSRRDAbleCheckReq(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val csr_id = UInt(p(CSRID_WIDTH).W)
  val rob_loc = UInt((p(ROBID_WIDTH) + p(FETCH_OFFSET)).W)
} 

class CSRRDAbleCheckResp(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val ready = Bool()
}
