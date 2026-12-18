package MyCPU.io

import chisel3._
import chisel3.util._

import MyCPU.config._
import org.chipsalliance.cde.config._

class CommitUpdateInfo(implicit p: Parameters) extends Bundle {
    val flush = Bool()
    val flush_pc = UInt(p(ADDR_WIDTH).W)
    val pc = UInt(p(ADDR_WIDTH).W)
    val isCall = Bool()
    val isReturn = Bool()
    val rasTopPtr = UInt(log2Ceil(p(RASParam).RASSize + 1).W)
    val redirectIdx = UInt(log2Ceil(p(FETCH_WIDTH)).W)
}

class ROBTargetUpdateInfo(implicit p: Parameters) extends Bundle {
    val valid = Bool()
    val flush_pc = UInt(p(ADDR_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
}

class ROBRdyUpdateInfo(implicit p: Parameters) extends Bundle {
    val valid = Bool()
    val rdy = Bool()
    val robLoc = UInt(p(ROBID_WIDTH).W)
}

class ROBExceptionUpdateInfo(implicit p: Parameters) extends Bundle {
    val valid = Bool()
    val robLoc = UInt(p(ROBID_WIDTH).W)
    // to do, add exception type
    val exceptionType = UInt(p(EXCEPTION_WIDTH).W)
}

class ROBResultUpdateInfo(implicit p: Parameters) extends Bundle {
    val valid = Bool()
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val result = UInt(p(DATA_WIDTH).W)
}

class ROBHasPredErrUpdateInfo(implicit p: Parameters) extends Bundle {
    val valid = Bool()
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val hasPredErr = Bool()
}