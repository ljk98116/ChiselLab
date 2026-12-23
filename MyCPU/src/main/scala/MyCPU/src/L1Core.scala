package MyCPU

import chisel3._
import chisel3.util._

import MyCPU.config._
import MyCPU.io._
import MyCPU.frontend._
import MyCPU.middleend._
import MyCPU.backend._
import MyCPU.cache._
import org.chipsalliance.cde.config._
import MyCPU.utils._

// including L1 Cache and crossbar
// to do: processor state broadcast to prev stages
// processor state broadcast through wire use piperegs per 4 cycles
// [4 x percycle delay] pipe processor statejj
class L1Core(implicit p: Parameters) extends Module {
  val bankNum = p(LDU_NUM) + p(STU_NUM)
  val io = IO(new Bundle {
    val itlb_refill_req = Output(new ITLBRefillReq)
    val dtlb_refill_reqs = Output(Vec(bankNum, new DTLBRefillReq))
    val axi = new AXI4(p(ADDR_WIDTH), p(DATA_WIDTH), 4)
  })

  val frontEnd = Module(new FrontEnd)
  val middleEnd = Module(new MiddleEnd)
  val backEnd = Module(new BackEnd)

  val icache = Module(new ICache)
  val itlb = Module(new ITLB(32))

  val dcache = Module(new DCache)
  val dtlb = Module(new DTLB(64))

  val middle_end_broadcaster = Module(new RedirectBroadcaster)
  val front_end_broadcaster = Module(new RedirectBroadcaster)

  val middleend_freeregid_broadcaster = Module(new BroadCaster(Vec(p(FETCH_WIDTH), new FreeRegIdBufferWriteReq)))
  
  // to do: axi crossbar
  val crossbar = Module(new AXI4Crossbar(1, 2))

  val memory = Module(new AXI4Sram(0x2000000, p(ADDR_WIDTH), p(DATA_WIDTH), 4))

  // frontend <> icache
  frontEnd.io.icache_stall_req := icache.io.if2_icache_stall_req
  frontEnd.io.if2_icache_hit := icache.io.if2_icache_hit
  frontEnd.io.if2_insts := icache.io.if2_icacheline_resp
  frontEnd.io.if2_predecode := icache.io.if2_predecode
  frontEnd.io.if2_mshr_id := icache.io.if2_mshr_id
  frontEnd.io.if2_mshr_id_valid := icache.io.if2_mshr_id_valid

  icache.io.if0_icache_req := frontEnd.io.if0_icache_req

  icache.io.if2_stall := frontEnd.io.if2_stall
  icache.io.if1_stall := frontEnd.io.if1_stall

  icache.io.if1_flush := frontEnd.io.if1_flush
  icache.io.if2_flush := frontEnd.io.if2_flush

  icache.io.if5_mshr_id := frontEnd.io.if5_mshr_id
  icache.io.if5_mshr_id_valid := frontEnd.io.if5_mshr_id_valid
  icache.io.if5_refill_pa := frontEnd.io.if5_refill_pa
  
  frontEnd.io.if5_inst_ready := icache.io.if5_inst_ready
  frontEnd.io.if5_cacheline := icache.io.if5_cacheline
  frontEnd.io.if5_meta_info := icache.io.if5_meta_info

  // frontend <> itlb
  itlb.io.req := frontEnd.io.if0_itlb_req
  frontEnd.io.if1_itlb_resp := itlb.io.resp
  itlb.io.flush := front_end_broadcaster.io.redirect_output.flush
  itlb.io.if1_stall := frontEnd.io.if1_stall
  itlb.io.update := 0.U.asTypeOf(new ITLBUpdateInfo)

  // itlb > icache
  icache.io.if1_itlb_resp := itlb.io.resp
  io.itlb_refill_req := itlb.io.refill_req

  // icache <> broadcaster
  icache.io.commit_flush := front_end_broadcaster.io.redirect_output.flush

  // icache <> crossbar
  icache.io.axi4_master.ar <> crossbar.io.slave_axi4s(0).ar
  icache.io.axi4_master.r <> crossbar.io.slave_axi4s(0).r
  icache.io.axi4_master.aw <> crossbar.io.slave_axi4s(0).aw
  icache.io.axi4_master.w <> crossbar.io.slave_axi4s(0).w
  icache.io.axi4_master.b <> crossbar.io.slave_axi4s(0).b

  // frontend <> middleend
  middleEnd.io.if5_pc_vec_i := frontEnd.io.if5_pc_vec
  middleEnd.io.if5_inst_i := frontEnd.io.if5_inst
  middleEnd.io.if5_instValid_i := frontEnd.io.if5_instValid
  middleEnd.io.if5_br_pred_info_vec_i := frontEnd.io.if5_br_pred_info_vec

  frontEnd.io.stall_from_backpipe := 
    middleEnd.io.rename1_stall || middleEnd.io.rename2_stall ||
    middleEnd.io.if5_stall

  frontEnd.io.wb1_l1_btb_update <> middleEnd.io.wb1_l1_btb_update
  frontEnd.io.wb1_predictor_update <> middleEnd.io.wb1_predictor_update

  // to do: jal redirect from decode

  // middleend <> backend
  backEnd.io.ldu_uops := middleEnd.io.load_uops
  backEnd.io.stu_uops := middleEnd.io.store_uops
  backEnd.io.alu_uops := middleEnd.io.alu_uops
  backEnd.io.mult_uops := middleEnd.io.mult_uops
  backEnd.io.div_uops := middleEnd.io.div_uops
  backEnd.io.rem_uops := middleEnd.io.rem_uops
  backEnd.io.sys_uops := middleEnd.io.sys_uops

  backEnd.io.freeRegIdBufferResp := middleEnd.io.freeRegIdBufferResp
  backEnd.io.dispatch1_uops := middleEnd.io.inorder_uops

  middleEnd.io.commit_regid_write_back.bits := middleend_freeregid_broadcaster.io.req_output
  middleEnd.io.commit_regid_write_back.valid := middleend_freeregid_broadcaster.io.valid_output
  middleend_freeregid_broadcaster.io.last_stage_ready := middleEnd.io.commit_regid_write_back.ready

  middleend_freeregid_broadcaster.io.last_stage_req := backEnd.io.freeRegIdBufferUpdate.bits
  middleend_freeregid_broadcaster.io.last_stage_valid := backEnd.io.freeRegIdBufferUpdate.valid
  backEnd.io.freeRegIdBufferUpdate.ready := middleend_freeregid_broadcaster.io.ready_output

  middleEnd.io.commit_robId_write_back := backEnd.io.freeRobIdBufferUpdate
  middleEnd.io.inorder_locs := backEnd.io.inorder_locs
  middleEnd.io.aluResult := backEnd.io.aluResult
  
  middleEnd.io.commit1_has_checkpoint := RegNext(backEnd.io.commit1_has_checkpoint)
  middleEnd.io.inorder_csr_locs := backEnd.io.inorder_csr_locs
  middleEnd.io.has_prev_csr_loc := backEnd.io.has_prev_csr_loc

  middleEnd.io.stall_from_backpipe := backEnd.io.issue0_stall
  middleEnd.io.loadRAWHarvard <> backEnd.io.load_raw_harvards
  middleEnd.io.commit_refill_write_back <> backEnd.io.commit_refill_write_back
  middleEnd.io.ftq_release_reqs <> backEnd.io.ftq_release_reqs
  backEnd.io.ftq_ex_stalls := middleEnd.io.ftq_ex_stalls

  // backend <> dcache
  dcache.io.mem0_bank_reqs := backEnd.io.mem0_bank_reqs

  backEnd.io.dcache_refill_resp := dcache.io.dcache_refill_resp
  backEnd.io.dcache_way_refill_resp := dcache.io.dcache_refill_way_update
  backEnd.io.mem3_dcache_hitInfos := dcache.io.mem3_dcache_hitInfos
  backEnd.io.storeBufferDeqEnables := dcache.io.storeBufferDeqEnables
  backEnd.io.mem2_dtlb_miss_infos := dcache.io.mem2_dtlb_miss_infos
  dcache.io.mem5_wb_buffer_enq := backEnd.io.mem5_wr_enqs
  dcache.io.flush := backEnd.io.commit_redirect.bits.flush
  backEnd.io.mem3_mshr_stall := dcache.io.mem3_mshr_stall
  backEnd.io.dcache_wr_enq_ready := dcache.io.dcache_wr_enq_ready

  // backend <> dtlb
  dtlb.io.flush := backEnd.io.commit_redirect.bits.flush
  // assume dtlb always hit, then when mshr stall, stall read dtlb
  dtlb.io.mem2_stall := backEnd.io.mem3_mshr_stall

  dtlb.io.mem1_reqs := backEnd.io.mem1_dtlb_reqs
  // to do: pagewalker
  dtlb.io.update := VecInit((0 until p(STU_NUM) + p(LDU_NUM)).map(i =>
    0.U.asTypeOf(new DTLBUpdateInfo)  
  ))

  io.dtlb_refill_reqs := dtlb.io.refill_reqs

  // dcache <> dtlb
  dcache.io.mem2_dtlb_resps := dtlb.io.mem2_resps

  // dcache <> crossbar
  dcache.io.axi4_master.ar <> crossbar.io.slave_axi4s(1).ar
  dcache.io.axi4_master.r <> crossbar.io.slave_axi4s(1).r
  dcache.io.axi4_master.aw <> crossbar.io.slave_axi4s(1).aw
  dcache.io.axi4_master.w <> crossbar.io.slave_axi4s(1).w
  dcache.io.axi4_master.b <> crossbar.io.slave_axi4s(1).b

  // crossbar <> io
  io.axi.ar <> crossbar.io.master_axi4s(0).ar
  io.axi.r <> crossbar.io.master_axi4s(0).r
  io.axi.aw <> crossbar.io.master_axi4s(0).aw
  io.axi.w <> crossbar.io.master_axi4s(0).w
  io.axi.b <> crossbar.io.master_axi4s(0).b

  // broadcasters
  middle_end_broadcaster.io.last_stage_redirect := backEnd.io.commit_redirect.bits
  backEnd.io.commit_redirect.ready := middle_end_broadcaster.io.ready_output
  middle_end_broadcaster.io.last_stage_ready := front_end_broadcaster.io.ready_output
  front_end_broadcaster.io.last_stage_redirect := middle_end_broadcaster.io.redirect_output
  middle_end_broadcaster.io.last_stage_valid := backEnd.io.commit_redirect.valid
  front_end_broadcaster.io.last_stage_valid := middle_end_broadcaster.io.valid_output

  frontEnd.io.commit_redirect.bits := front_end_broadcaster.io.redirect_output
  frontEnd.io.commit_redirect.valid := front_end_broadcaster.io.valid_output

  middleEnd.io.commit_redirect.bits := middle_end_broadcaster.io.redirect_output
  middleEnd.io.commit_redirect.valid := middle_end_broadcaster.io.valid_output

  front_end_broadcaster.io.last_stage_ready := frontEnd.io.commit_redirect.ready

  memory.io.axi4_slave.ar <> crossbar.io.master_axi4s(0).ar
  memory.io.axi4_slave.r <> crossbar.io.master_axi4s(0).r
  memory.io.axi4_slave.aw <> crossbar.io.master_axi4s(0).aw
  memory.io.axi4_slave.w <> crossbar.io.master_axi4s(0).w
  memory.io.axi4_slave.b <> crossbar.io.master_axi4s(0).b
}