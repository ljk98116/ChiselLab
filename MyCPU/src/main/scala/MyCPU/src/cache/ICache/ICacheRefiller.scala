package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._

// if1 judge if mshr item can merge
// do replace policy read when at sRead's last cycle
// access axi4 memory
class ICacheRefiller(MSHRQueueSize: Int)(implicit p: Parameters) extends Module {
    val pa_bits = (new PhysicalAddress).GetWidth
    val io = IO(new Bundle {
        // from icache sram
        val if1_icache_refill_req = Input(new CacheRefillReq)
        // to pipeline if2 stage
        val if2_mshr_id = Output(UInt(log2Ceil(MSHRQueueSize).W))
        val if2_mshr_id_valid = Output(Bool())
        // to replace policy module
        val icacheReplaceRefillReq = Output(new ReplacePolicyRefillReqInfo)
        // to icache sram
        val icache_refill_resp = Output(new ICacheRefillResp)
        val icache_refill_mshr_id = Output(UInt(log2Ceil(MSHRQueueSize).W))
        val icache_refill_mshr_id_valid = Output(Bool())
        val if2_mshr_enqReady = Output(Bool())
        // as master send req to crossbar
        val axi4_master = new AXI4(pa_bits, p(DATA_WIDTH), 4)
    })

    val mshr_buffer = Module(new ICacheMSHRQueue(MSHRQueueSize))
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

    val beatCnt = RegInit(0.U(p(L1CacheOffsetBits).W))

    mshr_buffer.io.enq := io.if1_icache_refill_req.asTypeOf(new CacheRefillReq)
    // sIdle read MSHRQueue deq
    mshr_buffer.io.deq_ready := (state === sResp)

    io.if2_mshr_enqReady := mshr_buffer.io.enq_ready

    refill_start := mshr_buffer.io.deq.valid

    refill_pa := mshr_buffer.io.deq.paddr
    refill_mshr_id := mshr_buffer.io.deq.mshr_id
    refill_mshr_id_valid := mshr_buffer.io.deq.valid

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
    io.axi4_master.r.ready := (state === sRead)

    // resp
    io.icache_refill_resp.valid := (state === sResp)
    for(i <- 0 until p(L1CacheLineLength)) {
        if((i % 2) == 0) {
            io.icache_refill_resp.data(i) := cacheLineBuffer(i / 2)(p(INST_WIDTH) - 1, 0)
        }
        else {
            io.icache_refill_resp.data(i) := cacheLineBuffer(i / 2)(p(DATA_WIDTH) - 1, p(INST_WIDTH))
        }
    }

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

    io.icache_refill_mshr_id := refill_mshr_id
    io.icache_refill_mshr_id_valid := refill_mshr_id_valid
}