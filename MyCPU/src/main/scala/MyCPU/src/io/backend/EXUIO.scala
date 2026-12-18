package MyCPU.io

import chisel3._
import chisel3.util._

import MyCPU.config._
import org.chipsalliance.cde.config._

class PRFWriteReq(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val HasRd = Bool()
    val result = UInt(p(DATA_WIDTH).W)
    val rd = UInt(p(AREG_WIDTH).W)
    val pd = UInt(p(PREG_WIDTH).W)
}

class PRFReadReq(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val pd = UInt(p(PREG_WIDTH).W)
}

class PRFEntry(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val value = UInt(p(DATA_WIDTH).W)
}

class ALUResult(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val HasRd = Bool()
    val result = UInt(p(DATA_WIDTH).W)
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val branchPredInfo = new BranchPredInfo
    val hasPredErr = Bool()
    val flush_pc = UInt(p(ADDR_WIDTH).W)
    val FTQId = UInt(log2Ceil(p(FTQ_SIZE)).W)
    val exceptionType = UInt(p(EXCEPTION_WIDTH).W)
}

class AGUResult(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val HasRd = Bool()
    val addr = UInt(p(DATA_WIDTH).W)
    val wdata = UInt(p(DATA_WIDTH).W)
    val mask = UInt(p(DATA_WIDTH).W)
    val is_sign_ext = Bool()
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val wen = Bool()
    val pc = UInt(p(ADDR_WIDTH).W)
    val flush_pc = UInt(p(ADDR_WIDTH).W)
}

class LDUResult(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val HasRd = Bool()
    val result = UInt(p(DATA_WIDTH).W)
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val flush_pc = UInt(p(ADDR_WIDTH).W)
}

class SysResult(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val HasRd = Bool()
    val result = UInt(p(DATA_WIDTH).W)
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val flush_pc = UInt(p(ADDR_WIDTH).W)
    val hasPredErr = Bool() // used as exception flag here
    val exceptionType = UInt(p(EXCEPTION_WIDTH).W)
    val FTQId = UInt(log2Ceil(p(FTQ_SIZE)).W)
}

class ALUInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val bankNum = p(FETCH_WIDTH)
    val perBankSize = (p(FTQ_SIZE) + bankNum - 1) / bankNum
    val ptrWidth = log2Ceil(perBankSize)

    val valid = Bool()
    val HasRd = Bool()
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val branchPredInfo = new BranchPredInfo
    val FTQId = UInt(log2Ceil(p(FTQ_SIZE)).W)
}

class LDUInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val pc = UInt(p(ADDR_WIDTH).W)
    val imm = UInt(p(DATA_WIDTH).W)
    val funct3 = UInt(3.W)
    val opcode = UInt(7.W)
    val HasRd = Bool()
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)    
    val ps1_data = UInt(p(DATA_WIDTH).W)  
}

class STUInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val pc = UInt(p(ADDR_WIDTH).W)
    val imm = UInt(p(DATA_WIDTH).W)
    val funct3 = UInt(3.W)
    val opcode = UInt(7.W)
    val HasRd = Bool()
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val ps1_data = UInt(p(DATA_WIDTH).W)  
    val ps2_data = UInt(p(DATA_WIDTH).W)
}

class SYSEXUInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val bankNum = p(FETCH_WIDTH)
    val perBankSize = (p(FTQ_SIZE) + bankNum - 1) / bankNum
    val ptrWidth = log2Ceil(perBankSize)

    val valid = Bool()
    val pc = UInt(p(ADDR_WIDTH).W)
    val imm = UInt(p(DATA_WIDTH).W)
    val funct3 = UInt(3.W)
    val funct7 = UInt(7.W)
    val opcode = UInt(7.W)
    val HasRd = Bool()
    val pd = UInt(p(PREG_WIDTH).W)
    val robLoc = UInt(p(ROBID_WIDTH).W)
    val branchPredInfo = new BranchPredInfo
    val ps1_data = UInt(p(DATA_WIDTH).W)  
    val ps2_data = UInt(p(DATA_WIDTH).W)
    val rs1 = UInt(p(AREG_WIDTH).W)
    val FTQId = UInt(log2Ceil(p(FTQ_SIZE)).W)
}

class IntegerUnitInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val funct3 = UInt(3.W)
    val funct7 = UInt(7.W)
    val data1 = UInt(p(DATA_WIDTH).W)
    val data2 = UInt(p(DATA_WIDTH).W)
    val pc = UInt(p(ADDR_WIDTH).W)
    val imm = UInt(p(DATA_WIDTH).W)
    val is_lui = Bool()
    val is_auipc = Bool()
    val is_i_type = Bool()
    val is_w_ext = Bool()
}

class BranchUnitInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val is_jal = Bool()
    val funct3 = UInt(3.W)
    val data1 = UInt(p(DATA_WIDTH).W)
    val data2 = UInt(p(DATA_WIDTH).W) 
    val pc = UInt(p(ADDR_WIDTH).W)
    val imm = UInt(p(DATA_WIDTH).W)   
}

class MultUnitInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val funct3 = UInt(3.W)
    val data1 = UInt(p(DATA_WIDTH).W)
    val data2 = UInt(p(DATA_WIDTH).W)
    val isW = Bool()
}

class DivUnitInputInfo(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val funct3 = UInt(3.W) 
    val data1 = UInt(p(DATA_WIDTH).W)
    val data2 = UInt(p(DATA_WIDTH).W)   
    val isW = Bool() 
}