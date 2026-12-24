package MyCPU.middleend

import chisel3._
import chisel3.util._

import MyCPU.config._
import MyCPU.io._
import org.chipsalliance.cde.config._
import MyCPU.utils._

class FTQEntry(implicit p: Parameters) extends Bundle with HasValid {
  val valid = Bool()
  val pc = UInt(p(ADDR_WIDTH).W)
  val branch_pred_info = new BranchPredInfo
}

class FTQ(implicit p: Parameters) extends Module {
  
  val bankNum = p(FETCH_WIDTH)
  val perBankSize = (p(FTQ_SIZE) + bankNum - 1) / bankNum
  val ptrWidth = log2Ceil(perBankSize)
  val bankBits = log2Ceil(bankNum)

  val io = IO(new Bundle {
    val commit_redirect = Input(new CommitUpdateInfo)
    val stall_from_backpipe = Input(Bool())
    val if5_pc_vec = Input(Vec(p(FETCH_WIDTH), UInt(p(ADDR_WIDTH).W)))
    val if5_instValid = Input(Vec(p(FETCH_WIDTH), Bool()))
    val if5_br_pred_info_vec = Input(Vec(p(FETCH_WIDTH), new BranchPredInfo))
    val FTQIds = Output(Vec(p(FETCH_WIDTH), UInt(log2Ceil(p(FTQ_SIZE)).W)))
    // get prf wb 's aluResult
    val wb_ftq_update = Input(Vec(bankNum, new FTQUpdateInfo))
    // rob deq enable
    val ftq_release_reqs = Flipped(DecoupledIO(Vec(p(FETCH_WIDTH), new FTQReleaseReq)))
    // when FTQ is full, stall frontend
    val if5_stall = Output(Bool())    
    val wb1_l1_btb_update = DecoupledIO(Vec(p(FETCH_WIDTH), new L1BTBUpdateInfo))
    val wb1_predictor_update = DecoupledIO(Vec(p(FETCH_WIDTH), new PredictorUpdateInfo))
  })

  val tail = RegInit(0.U(ptrWidth.W))
  val head = RegInit(0.U(ptrWidth.W))

  val banks = Seq.tabulate(bankNum)(b => 
    Module(new LUTRAMImpl(perBankSize, new FTQEntry, "FTQBank_" + b.toString()))
  )

  val hasPredErrorBanks = Seq.tabulate(bankNum)(b => 
    RegInit(0.U(perBankSize.W))
  )

  val rdyBanks = Seq.tabulate(bankNum)(b => 
    RegInit(0.U(perBankSize.W))
  )

  val atROBTopBanks = Seq.tabulate(bankNum)(b => 
    RegInit(0.U(perBankSize.W))  
  )

  val realTargetBanks = Seq.tabulate(bankNum)(b =>
    Module(new LUTRAMImpl(perBankSize, UInt(p(ADDR_WIDTH).W), "FTQ_realTargetBank_" + b.toString()))
  )

  val canDeq = WireInit(false.B)
  val canEnq = WireInit(false.B)

  val headItems = WireInit(VecInit(
    Seq.fill(bankNum)(0.U.asTypeOf(new FTQEntry))
  ))

  headItems := VecInit((0 until bankNum).map(b => {
    val headItem = banks(b).io.rdata.asTypeOf(new FTQEntry)
    headItem
  }))

  dontTouch(headItems)
  
  val headRdys = (0 until bankNum).map(b => rdyBanks(b)(head))
  val headHasPredErrors = (0 until bankNum).map(b => hasPredErrorBanks(b)(head))
  val headAtROBTops = (0 until bankNum).map(b => atROBTopBanks(b)(head))
  val headRealTargets = (0 until bankNum).map(b => realTargetBanks(b).io.rdata)

  // keep state until ftq release ready
  val wb1_l1_btb_update_ready = RegInit(false.B)
  wb1_l1_btb_update_ready := Mux(io.ftq_release_reqs.ready, false.B, io.wb1_l1_btb_update.ready || wb1_l1_btb_update_ready)

  val last_ftq_release_req = RegInit(0.U.asTypeOf(Vec(p(FETCH_WIDTH), new FTQReleaseReq)))
  val last_ftq_release_req_valid = RegInit(false.B)
  when(io.ftq_release_reqs.valid) {
    last_ftq_release_req := io.ftq_release_reqs.bits
    last_ftq_release_req_valid := true.B
  }.otherwise {
    last_ftq_release_req := 0.U.asTypeOf(Vec(p(FETCH_WIDTH), new FTQReleaseReq))
    last_ftq_release_req_valid := false.B
  }

  io.ftq_release_reqs.ready := wb1_l1_btb_update_ready && io.wb1_predictor_update.ready

  // when l1 btb and predictor update done, then ftq can deq
  canDeq := (0 until bankNum).map(b => {
    (headItems(b).valid && headRdys(b) && headAtROBTops(b)) || !headItems(b).valid
  }).reduce(_&_) && last_ftq_release_req_valid

  canEnq := (0 until bankNum).map(b => 
    io.if5_instValid(b) && 
    !io.stall_from_backpipe && 
    (tail + 1.U) =/= head &&
    io.if5_br_pred_info_vec(b).isBranch
  ).reduce(_|_)

  tail := Mux(io.commit_redirect.flush, 0.U, tail + canEnq.asUInt)
  head := Mux(io.commit_redirect.flush, 0.U, head + canDeq.asUInt)

  io.wb1_l1_btb_update.valid := (0 until bankNum).map(b => {
    headItems(b).valid && headRdys(b) && headAtROBTops(b) || !headItems(b).valid
  }).reduce(_|_)

  io.wb1_predictor_update.valid := (0 until bankNum).map(b => {
    headItems(b).valid && headRdys(b) && headAtROBTops(b) || !headItems(b).valid
  }).reduce(_|_)

  // get minredirect idx
  val minredirect_idx = WireInit(0.U(log2Ceil(p(FETCH_WIDTH)).W))

  // when recv flush signal, headItems is valid to update l1 btb & predictor
  for(i <- 0 until p(FETCH_WIDTH)) {
    io.wb1_l1_btb_update.bits(i).valid := headItems(i).valid && 
      !(io.commit_redirect.flush && i.U > io.commit_redirect.redirectIdx)
    io.wb1_l1_btb_update.bits(i).pc := headItems(i).pc
    io.wb1_l1_btb_update.bits(i).target := headRealTargets(i)
    io.wb1_l1_btb_update.bits(i).isCall := headItems(i).branch_pred_info.isCall
    io.wb1_l1_btb_update.bits(i).isReturn := headItems(i).branch_pred_info.isReturn

    io.wb1_predictor_update.bits(i).valid := headItems(i).valid && 
      !(io.commit_redirect.flush && i.U > io.commit_redirect.redirectIdx)
    io.wb1_predictor_update.bits(i).pc := headItems(i).pc
    io.wb1_predictor_update.bits(i).counter := headItems(i).branch_pred_info.counter
    io.wb1_predictor_update.bits(i).misPred := headHasPredErrors(i)
    io.wb1_predictor_update.bits(i).ghist := headItems(i).branch_pred_info.ghist
    io.wb1_predictor_update.bits(i).lhist := headItems(i).branch_pred_info.lhist
    io.wb1_predictor_update.bits(i).taken := 
      (headItems(i).pc + 4.U) =/= headRealTargets(i)
    io.wb1_predictor_update.bits(i).isCond := headItems(i).branch_pred_info.isCond
  }

  io.if5_stall := (tail + 1.U) === head
  // enq
  for(i <- 0 until bankNum) {
    val enqItem = WireInit(0.U.asTypeOf(new FTQEntry))
    val enq_rdy_mask = WireInit(0.U(perBankSize.W))
    val enq_atRobTop_mask = WireInit(0.U(perBankSize.W))
    val enq_hasPredError_mask = WireInit(0.U(perBankSize.W))

    val update_atRobTop_mask = WireInit(0.U(perBankSize.W))
    val update_rdy_mask = WireInit(0.U(perBankSize.W))
    val update_hasPredError_mask = WireInit(0.U(perBankSize.W))

    io.FTQIds(i) := Cat(tail, i.U(bankBits.W))
    
    when(io.ftq_release_reqs.valid) {
      update_atRobTop_mask := 1.U << (io.ftq_release_reqs.bits(i).FTQId(
        log2Ceil(p(FTQ_SIZE)) - 1, log2Ceil(p(FETCH_WIDTH))
      ))
    }

    // only mark branch inst as valid
    when(canEnq && io.if5_instValid(i) && io.if5_br_pred_info_vec(i).isBranch) {
      enqItem.valid := true.B
      enqItem.pc := io.if5_pc_vec(i)
      enqItem.branch_pred_info := io.if5_br_pred_info_vec(i)
    }

    // reset rdy/hasPredError/atROBTop
    enq_rdy_mask := ~(1.U << tail)
    enq_hasPredError_mask := ~(1.U << tail)
    enq_atRobTop_mask := ~(1.U << tail)

    banks(i).io.en := !(reset.asBool)
    banks(i).io.raddr := head
    banks(i).io.wen := enqItem.valid
    banks(i).io.waddr := tail
    banks(i).io.wdata := enqItem.asUInt
    banks(i).io.mask := ~(0.U)(enqItem.getWidth.W)

    realTargetBanks(i).io.en := !(reset.asBool)
    realTargetBanks(i).io.raddr := head
    realTargetBanks(i).io.wen := false.B
    realTargetBanks(i).io.waddr := 0.U
    realTargetBanks(i).io.wdata := 0.U
    realTargetBanks(i).io.mask := ~(0.U)(p(ADDR_WIDTH).W)

    when(io.wb_ftq_update(i).valid) {
      update_rdy_mask := 
        1.U << io.wb_ftq_update(i).FTQId(log2Ceil(p(FTQ_SIZE)) - 1, log2Ceil(p(FETCH_WIDTH)))
      
      update_hasPredError_mask := io.wb_ftq_update(i).hasPredErr << 
        io.wb_ftq_update(i).FTQId(log2Ceil(p(FTQ_SIZE)) - 1, log2Ceil(p(FETCH_WIDTH)))
      
      realTargetBanks(i).io.wen := true.B
      realTargetBanks(i).io.waddr := io.wb_ftq_update(i).FTQId(log2Ceil(p(FTQ_SIZE)) - 1, log2Ceil(p(FETCH_WIDTH)))
      realTargetBanks(i).io.wdata := io.wb_ftq_update(i).flush_pc
      realTargetBanks(i).io.mask := ~(0.U)(p(ADDR_WIDTH).W)
    }

    when(io.if5_instValid(i)) {
      rdyBanks(i) := (rdyBanks(i) & enq_rdy_mask) | update_rdy_mask
      atROBTopBanks(i) := (atROBTopBanks(i) & enq_atRobTop_mask) | update_atRobTop_mask
      hasPredErrorBanks(i) := (hasPredErrorBanks(i) & enq_hasPredError_mask) | update_hasPredError_mask
    }
    .otherwise {
      rdyBanks(i) := rdyBanks(i) | update_rdy_mask
      atROBTopBanks(i) := atROBTopBanks(i) | update_atRobTop_mask
      hasPredErrorBanks(i) := hasPredErrorBanks(i) | update_hasPredError_mask      
    }
  }

}