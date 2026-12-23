package MyCPU.middleend

import chisel3._
import chisel3.util._
import chisel3.util.experimental.decode._

import org.chipsalliance.cde.config._
import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// 5 stage
// decode -> rename1 -> rename2 -> dispatch1 -> dispatch2
class MiddleEnd(implicit p: Parameters) extends Module {
    val bankNum = p(FETCH_WIDTH)
    val perBankSize = (p(FTQ_SIZE) + bankNum - 1) / bankNum
    val ptrWidth = log2Ceil(perBankSize)

    val io = IO(new Bundle {
        //from if5
        val if5_pc_vec_i = Input(Vec(p(FETCH_WIDTH), UInt(p(ADDR_WIDTH).W)))
        val if5_inst_i = Input(Vec(p(FETCH_WIDTH), UInt(p(DATA_WIDTH).W)))
        val if5_instValid_i = Input(Vec(p(FETCH_WIDTH), Bool()))
        val if5_br_pred_info_vec_i = Input(Vec(p(FETCH_WIDTH), new BranchPredInfo))

        // commit stage io
        val commit_redirect = Flipped(DecoupledIO(new CommitUpdateInfo))
        val commit1_has_checkpoint = Input(Bool())
        val stall_from_backpipe = Input(Bool())
        val commit_refill_write_back = Flipped(DecoupledIO(Vec((1 << p(AREG_WIDTH)), new RATCommitEntry)))
        val commit_regid_write_back = Flipped(DecoupledIO(Vec(p(FETCH_WIDTH), new FreeRegIdBufferWriteReq)))
        val commit_robId_write_back = Input(Vec(p(FETCH_WIDTH), new ROBFreeIdWriteReq))
        val loadRAWHarvard = Flipped(DecoupledIO(new LoadRAWHarvardInfo))
        val freeRegIdBufferResp = Output(Vec(p(FETCH_WIDTH), new FreeRegIdBufferReadResp))
        // to prf or others
        val checkPointInfo = Output(new CheckPointInfo)
        // to front end
        val if5_stall = Output(Bool())
        val rename1_stall = Output(Bool())
        val rename2_stall = Output(Bool())
        val wb1_l1_btb_update = DecoupledIO(Vec(p(FETCH_WIDTH), new L1BTBUpdateInfo))
        val wb1_predictor_update = DecoupledIO(Vec(p(FETCH_WIDTH), new PredictorUpdateInfo))
        // to issue enq stage
        val load_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        val store_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        val alu_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        val mult_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        val div_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        val rem_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        val sys_uops = Output(Vec(p(FETCH_WIDTH), new uOp)) 
        // to rob[dispatch1]
        val inorder_uops = Output(Vec(p(FETCH_WIDTH), new uOp))
        // rob tails
        val inorder_locs = Input(Vec(p(FETCH_WIDTH), UInt(p(ROBID_WIDTH).W)))
        val inorder_csr_locs = Input(Vec(p(FETCH_WIDTH), UInt(p(ROBID_WIDTH).W)))
        val has_prev_csr_loc = Input(Vec(p(FETCH_WIDTH), Bool()))
        // from backend
        val aluResult = Input(Vec(p(ALU_NUM), new ALUResult))
        val ftq_ex_stalls = Output(Vec(p(ALU_NUM), Bool()))
        // rob deq enable
        val ftq_release_reqs = Flipped(DecoupledIO(Vec(p(FETCH_WIDTH), new FTQReleaseReq)))
    })

    val decode = Module(new DecodeStage)
    val rename = Module(new RenameStages)
    val dispatch = Module(new DispatchStage)
    val freeRegIdBuffer = Module(new FreeRegIdBuffer)
    val checkPointQueue = Module(new CheckPointQueue(64))
    val ratSpec = Module(new RATSpec)
    val mdp = Module(new StoreSet)
    val robFreeIdBuffer = Module(new ROBFreeIdBuffer)
    val ftq = Module(new FTQ)
    val ftq_wb_queue = Module(new FTQWbQueue)

    val flush = io.commit_redirect.bits.flush && io.commit_redirect.valid

    io.commit_redirect.ready := io.commit_redirect.valid
    
    ftq.io.commit_redirect := io.commit_redirect.bits
    ftq.io.if5_pc_vec := io.if5_pc_vec_i
    ftq.io.if5_instValid := io.if5_instValid_i
    ftq.io.if5_br_pred_info_vec := io.if5_br_pred_info_vec_i
    ftq.io.stall_from_backpipe := io.stall_from_backpipe || io.rename2_stall || io.rename1_stall
    
    ftq_wb_queue.io.flush := flush
    ftq_wb_queue.io.aluResult := io.aluResult

    io.ftq_ex_stalls := ftq_wb_queue.io.ftq_ex_stalls

    ftq.io.wb_ftq_update := ftq_wb_queue.io.wb_ftq_update

    io.wb1_l1_btb_update.bits := ftq.io.wb1_l1_btb_update.bits
    io.wb1_l1_btb_update.valid := ftq.io.wb1_l1_btb_update.valid
    ftq.io.wb1_l1_btb_update.ready := io.wb1_l1_btb_update.ready

    io.wb1_predictor_update.bits := ftq.io.wb1_predictor_update.bits
    io.wb1_predictor_update.valid := ftq.io.wb1_predictor_update.valid
    ftq.io.wb1_predictor_update.ready := io.wb1_predictor_update.ready

    ftq.io.ftq_release_reqs.valid := io.ftq_release_reqs.valid
    ftq.io.ftq_release_reqs.bits := io.ftq_release_reqs.bits
    io.ftq_release_reqs.ready := ftq.io.ftq_release_reqs.ready

    io.if5_stall := ftq.io.if5_stall

    decode.io.flush := flush
    decode.io.stall := io.stall_from_backpipe || io.rename2_stall || io.rename1_stall
    decode.io.if5_pc_vec_i := io.if5_pc_vec_i
    decode.io.if5_inst_i := io.if5_inst_i
    decode.io.if5_instValid_i := io.if5_instValid_i
    decode.io.if5_br_pred_info_vec_i := io.if5_br_pred_info_vec_i
    decode.io.FTQIds := ftq.io.FTQIds
    
    rename.io.decodeRes := decode.io.decodeRes_o
    rename.io.br_pred_info_vec := decode.io.br_pred_info_vec
    rename.io.flush := flush
    rename.io.stall_from_backpipe := io.stall_from_backpipe
    rename.io.deqReady := freeRegIdBuffer.io.deqReady

    io.rename2_stall := rename.io.rename2_stall

    freeRegIdBuffer.io.readReq := rename.io.freeRegBufferReadReq
    rename.io.freeRegBufferReadResp := freeRegIdBuffer.io.readResp
    io.freeRegIdBufferResp := freeRegIdBuffer.io.readResp

    ratSpec.io.rs1_rat_read_req := rename.io.rs1_rat_read_req
    rename.io.rs1_rat_read_resp := ratSpec.io.rs1_rat_read_resp

    ratSpec.io.rs2_rat_read_req := rename.io.rs2_rat_read_req
    rename.io.rs2_rat_read_resp := ratSpec.io.rs2_rat_read_resp

    ratSpec.io.rd_rat_read_req := rename.io.rd_rat_read_req
    rename.io.rd_rat_read_resp := ratSpec.io.rd_rat_read_resp    

    ratSpec.io.rd_rat_write_req := rename.io.rd_rat_write_req

    ratSpec.io.flush := flush
    
    ratSpec.io.commit_refill_write_back.bits := io.commit_refill_write_back.bits
    ratSpec.io.commit_refill_write_back.valid := io.commit_refill_write_back.valid
    io.commit_refill_write_back.ready := ratSpec.io.commit_refill_write_back.ready

    dispatch.io.renameRes_i := rename.io.renameRes

    dispatch.io.flush := flush
    dispatch.io.stall_from_backpipe := io.stall_from_backpipe
    dispatch.io.dispatch1_canSpecExec := mdp.io.dispatch1_canSpecExec
    dispatch.io.dispatch1_blockStIds := mdp.io.dispatch1_blockStIds
    dispatch.io.inorder_csr_locs := io.inorder_csr_locs
    dispatch.io.has_prev_csr_loc := io.has_prev_csr_loc

    io.load_uops := dispatch.io.load_uops
    io.store_uops := dispatch.io.store_uops
    io.alu_uops := dispatch.io.alu_uops
    io.sys_uops := dispatch.io.sys_uops
    io.mult_uops := dispatch.io.mult_uops
    io.div_uops := dispatch.io.div_uops
    io.rem_uops := dispatch.io.rem_uops
    
    io.inorder_uops := dispatch.io.inorder_uops

    dispatch.io.inorder_locs := io.inorder_locs

    checkPointQueue.io.commit_redirect := io.commit_redirect.bits
    checkPointQueue.io.enq := freeRegIdBuffer.io.currentHeads
    checkPointQueue.io.commit1_has_checkpoint := io.commit1_has_checkpoint

    freeRegIdBuffer.io.checkpointInfo := checkPointQueue.io.deq
    
    freeRegIdBuffer.io.writeReq.bits := io.commit_regid_write_back.bits
    freeRegIdBuffer.io.writeReq.valid := io.commit_regid_write_back.valid
    io.commit_regid_write_back.ready := freeRegIdBuffer.io.writeReq.ready

    mdp.io.loadRAWHarvardInfo <> io.loadRAWHarvard
    mdp.io.flush := flush
    mdp.io.stall_from_backpipe := io.stall_from_backpipe
    mdp.io.rename2_stall := io.rename2_stall
    mdp.io.rename1_stall := io.rename1_stall
    mdp.io.decode_pcs := VecInit(decode.io.decodeRes_o.map(_.pc))
    mdp.io.rename1_isLoadVec := rename.io.rename1_is_load
    mdp.io.rename1_isStoreVec := rename.io.rename1_is_store
    mdp.io.rename1_pcs := rename.io.rename1_pcs
    mdp.io.rename1_robIds := rename.io.rename1_robIds
    mdp.io.decode_pcValids := VecInit(decode.io.decodeRes_o.map(_.valid))

    io.rename1_stall := !robFreeIdBuffer.io.canDeq
    robFreeIdBuffer.io.flush := flush
    robFreeIdBuffer.io.commitWriteBack := io.commit_robId_write_back
    robFreeIdBuffer.io.rename1ReadReq := rename.io.robFreeIdAllocReq
    rename.io.robFreeIdAllocResp := robFreeIdBuffer.io.rename1ReadResp

    io.checkPointInfo := checkPointQueue.io.deq

}