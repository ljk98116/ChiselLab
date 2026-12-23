package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import _root_.MyCPU.cache

// if1 judge if mshr item can merge
// do replace policy read when at sRead's last cycle
// access axi4 memory
class ICacheRefiller(MSHRQueueSize: Int)(implicit p: Parameters) extends Module {
    val pa_bits = (new PhysicalAddress).GetWidth
    val io = IO(new Bundle {
        val flush = Input(Bool())
        // from icache sram
        val if2_icache_refill_req = Input(new CacheRefillReq)
        // to pipeline if2 stage
        val if2_mshr_id = Output(UInt(log2Ceil(MSHRQueueSize).W))
        val if2_mshr_id_valid = Output(Bool())
        // to replace policy module
        val icacheReplaceRefillReq = Output(new ReplacePolicyRefillReqInfo)
        // to icache sram
        val icache_refill_resp = Output(new ICacheRefillResp)
        val if2_mshr_enqReady = Output(Bool())
        // from pipeline if5 stage
        val if5_mshr_id_valid = Input(Bool())
        val if5_mshr_id   = Input(UInt(log2Ceil(MSHRQueueSize).W))
        val if5_refill_pa = Input(new PhysicalAddress)
        val if5_inst_ready = Output(Bool()) 
        val if5_cacheline = Output(Vec(p(L1CacheLineLength), UInt(p(INST_WIDTH).W))) 
        val if5_meta_info = Output(Vec(p(L1CacheLineLength), new ICacheBranchMetaInfo))   
        // as master send req to crossbar
        val axi4_master = new AXI4(pa_bits, p(DATA_WIDTH), 4)
    })

    val mshr_buffer = Module(new ICacheMSHRQueue(MSHRQueueSize))
    val predecoder = Module(new PreDecode)
    // not used as a reg, because
    val refill_start = WireInit(false.B)

    val refill_pa = RegInit(0.U.asTypeOf(new PhysicalAddress))
    val refill_mshr_id = RegInit(0.U(log2Ceil(MSHRQueueSize).W))
    val refill_mshr_id_valid = RegInit(false.B)

    val sIdle :: sAddr :: sRead :: sResp :: Nil = Enum(4)
    val state = RegInit(sIdle)
    val burst_len = p(L1CacheLineLength) >> 1
    // IDLE -> AR -> R -> Resp -> IDLE
    val cacheLineBuffer = RegInit(VecInit(
        Seq.fill(burst_len)(0.U(p(DATA_WIDTH).W))
    ))

    val beatCnt = RegInit(0.U(log2Ceil(burst_len).W))

    mshr_buffer.io.enq := io.if2_icache_refill_req.asTypeOf(new CacheRefillReq)
    // sIdle read MSHRQueue deq
    mshr_buffer.io.deq_ready := (state === sResp)
    mshr_buffer.io.flush := io.flush
    mshr_buffer.io.if5_mshr_id := io.if5_mshr_id
    mshr_buffer.io.if5_mshr_id_valid := io.if5_mshr_id_valid

    io.if2_mshr_enqReady := mshr_buffer.io.enq_ready

    refill_start := mshr_buffer.io.deq.valid

    refill_pa := Mux(state === sIdle, mshr_buffer.io.deq.paddr, refill_pa)
    refill_mshr_id := Mux(state === sIdle, mshr_buffer.io.deq.mshr_id, refill_mshr_id)
    refill_mshr_id_valid := Mux(state === sIdle, mshr_buffer.io.deq.valid, refill_mshr_id_valid)

    io.axi4_master.aw.bits.id := 0.U
    io.axi4_master.aw.bits.addr := 0.U
    io.axi4_master.aw.bits.burst := 0.U
    io.axi4_master.aw.bits.len := 0.U
    io.axi4_master.aw.bits.size := 0.U

    io.axi4_master.aw.valid := false.B
    io.axi4_master.w.bits.data := 0.U
    io.axi4_master.w.bits.last := 0.U
    io.axi4_master.w.bits.strb := 0.U

    io.axi4_master.w.valid := false.B
    io.axi4_master.b.ready := false.B
    // AR Channel
    io.axi4_master.ar.bits.id := 0.U
    io.axi4_master.ar.bits.burst := 1.U
    io.axi4_master.ar.bits.addr := refill_pa.bits
    io.axi4_master.ar.bits.len := (burst_len - 1).U
    io.axi4_master.ar.bits.size := log2Ceil(p(DATA_WIDTH) / 8).U // 4bytes/beat

    io.axi4_master.ar.valid := (state === sAddr)

    // R Channel
    io.axi4_master.r.ready := (state === sRead) || (state === sAddr)

    // resp
    io.icache_refill_resp.valid := state === sResp

    for(i <- 0 until p(L1CacheLineLength)) {
        if((i % 2) == 0) {
            io.icache_refill_resp.data(i) := cacheLineBuffer(i / 2)(p(INST_WIDTH) - 1, 0)
        }
        else {
            io.icache_refill_resp.data(i) := cacheLineBuffer(i / 2)(p(DATA_WIDTH) - 1, p(INST_WIDTH))
        }
    }

    predecoder.io.inst := io.icache_refill_resp.data
    io.icache_refill_resp.metaInfo := predecoder.io.icacheBranchMetaInfo

    io.icache_refill_resp.pa := refill_pa

    io.icacheReplaceRefillReq.valid := state === sResp
    io.icacheReplaceRefillReq.index := refill_pa.bits(
        p(ICacheIndexBits) + p(L1CacheOffsetBits) + p(FETCH_OFFSET) - 1,
        p(L1CacheOffsetBits) + p(FETCH_OFFSET)        
    )
    io.icacheReplaceRefillReq.mshr_id := refill_mshr_id
    // FSM
    switch(state) {
        is(sIdle) {
            when(refill_start) {
                state := sAddr
            }
        }
        is(sAddr) {
            when(io.axi4_master.ar.fire) {
                state := sRead
            }
        }
        is(sRead) {
            when(io.axi4_master.r.fire) {
                cacheLineBuffer(beatCnt) := io.axi4_master.r.bits.data
                beatCnt := beatCnt + 1.U
                when(io.axi4_master.r.bits.last) {
                    state := sResp
                }
            }
        }
        is(sResp) {
            beatCnt := 0.U
            state := sIdle
        }
    }

    io.if2_mshr_id := mshr_buffer.io.mshr_id
    io.if2_mshr_id_valid := mshr_buffer.io.mshr_id_valid

    mshr_buffer.io.icache_refill_valid := io.icache_refill_resp.valid
    mshr_buffer.io.icache_refill_mshr_id := refill_mshr_id
    mshr_buffer.io.icache_refill_data := io.icache_refill_resp.data
    mshr_buffer.io.icache_refill_pa := io.icache_refill_resp.pa
    mshr_buffer.io.icache_meta_info := io.icache_refill_resp.metaInfo

    io.if5_inst_ready := mshr_buffer.io.if5_inst_ready
    io.if5_cacheline := mshr_buffer.io.if5_cacheline
    io.if5_meta_info := mshr_buffer.io.if5_meta_info
}