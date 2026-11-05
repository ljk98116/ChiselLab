package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class DCache(implicit p: Parameters) extends Module {
    val readPortNum = p(LDU_NUM)
    val writePortNum = p(STU_NUM)
    val bankNum = writePortNum + readPortNum
    // use writePortNum as bankNum
    // copy readPortNum within a bank
    val bankBits = log2Ceil(bankNum)
    val pa_bits = (new PhysicalAddress).GetWidth
    val io = IO(new Bundle {
        val flush = Input(Bool())
        // mem0 stage, pre read cacheline and tagV(both need read cacheline)
        val mem0_bank_reqs = Input(Vec(bankNum, new DCacheReq))
        // mem2 stage, dtlb resps
        val mem2_dtlb_resps = Input(Vec(bankNum, new DTLBRespInfo))
        // judge bank output, may need to stall a pipeline
        // use bank output to access dtlb at mem1
        val mem1_dtlb_reqs = Output(Vec(bankNum, new DTLBReqInfo))
        // tlb miss, stall
        val mem2_dtlb_miss_infos = Output(Vec(bankNum, new DTLBMissInfo))
        // stall when mshr queue can not enq
        val mem3_mshr_stall = Output(Bool())
        val mem3_dcache_hitInfos = Output(Vec(bankNum, new DCacheHitInfo))
        val dcache_refill_resp = Output(new DCacheRefillResp)
        // stall when waiting queue can not enq
        val dcache_wr_enq_ready = Output(Bool())
        val mem5_wb_buffer_enq = Input(Vec(p(STU_NUM), new DCacheWriteReq))
        // to replace policy module
        val dcache_refill_way_update = Output(new ReplacePolicyRefillRespInfo)
        // when dcache write done, notify store buffer to deq
        val storeBufferDeqEnables = Output(Vec(p(STU_NUM), Bool()))
        val axi4_master = new AXI4(pa_bits, p(DATA_WIDTH), 4)
    })

    val sram = Module(new DCacheSram)
    val policy = Module(new pLRUReplacePolicy(bankNum, p(L1CacheWayNum)))
    val refiller = Module(new DCacheRefiller(p(DCacheMSHRNum)))
    val writeQueue = Module(new DCacheWriteQueue(8))
    val writeBackQueue = Module(new DCacheWbQueue(8))

    // sram io
    sram.io.flush := io.flush
    sram.io.mem0_bank_reqs := io.mem0_bank_reqs
    sram.io.mem2_dtlb_resps := io.mem2_dtlb_resps
    
    io.dcache_refill_resp := refiller.io.dcache_refill_resp

    sram.io.dcacheRefillResp := refiller.io.dcache_refill_resp
    sram.io.mem3_dcache_mshr_enqReady := refiller.io.mem3_dcache_mshr_enqReady

    io.mem1_dtlb_reqs := sram.io.mem1_dtlb_reqs
    io.mem2_dtlb_miss_infos := sram.io.mem2_dtlb_miss_infos
    io.mem3_mshr_stall := sram.io.mem3_mshr_stall
    io.mem3_dcache_hitInfos := sram.io.mem3_dcache_hitInfos

    refiller.io.mem3_dcache_refill_req := sram.io.mem3_refill_reqs

    sram.io.dcacheReplaceRefillResp := policy.io.refillResp

    policy.io.hitUpdate := sram.io.dcacheReplaceHitUpdate
    policy.io.refillUpdate := sram.io.dcacheRefillUpdate.asTypeOf(new ReplacePolicyRefillUpdateInfo)

    // dcache write queue io
    writeQueue.io.flush := io.flush
    writeQueue.io.mem5_wb_buffer_enq := io.mem5_wb_buffer_enq
    
    sram.io.mem6_wb_enq := writeQueue.io.deq
    io.dcache_wr_enq_ready := writeQueue.io.mem5_wb_buffer_enqReady

    // dcache write back queue io
    writeBackQueue.io.dcache_wb_refill_reqs := sram.io.dcache_wb_refill_reqs
    sram.io.dcache_wb_refill_buffer_enq_ready := writeBackQueue.io.dcache_wb_refill_buffer_enq_ready
    writeBackQueue.io.deqEnable := refiller.io.dcache_wb_deq_enable

    // refiller io
    refiller.io.flush := io.flush
    refiller.io.axi4_master <> io.axi4_master
    refiller.io.dcache_write_refill_stall := sram.io.dcache_write_refill_stall
    refiller.io.dcache_wb_req := writeBackQueue.io.dcache_wb_refill_deq
    

    // when writeQueue deq, then storebuffer can deq, bacause data has been written to dcache[must hit]
    io.storeBufferDeqEnables := VecInit((0 until p(STU_NUM)).map(i => 
        writeQueue.io.deq.idx === i.U    
    ))

    policy.io.refillReq := refiller.io.dcacheReplaceRefillReq
    io.dcache_refill_way_update := policy.io.refillResp
}