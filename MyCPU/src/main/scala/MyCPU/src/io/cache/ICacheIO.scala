package MyCPU.io

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._

class ICacheReadReq(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val index = UInt(p(ICacheIndexBits).W)
    val offset = UInt(p(L1CacheOffsetBits).W)
}

class ICacheLine(implicit p: Parameters) extends Bundle {
    val datas = Vec(p(L1CacheLineLength), UInt(p(INST_WIDTH).W))
}

class ICacheRefillResp(implicit p: Parameters) extends Bundle with HasValid {
    val valid = Bool()
    val pa = new PhysicalAddress
    val data = Vec(p(L1CacheLineLength), UInt(p(INST_WIDTH).W))
    val metaInfo = Vec(p(L1CacheLineLength), new ICacheBranchMetaInfo)
}

class ICacheBranchMetaInfo(implicit p: Parameters) extends Bundle {
    val isCall = Bool()
    val isReturn = Bool()
    val isDirectJump = Bool()
    val isIndirectJump = Bool()
    val isConditionalBranch = Bool()
    val isUnconditionalBranch = Bool()
}