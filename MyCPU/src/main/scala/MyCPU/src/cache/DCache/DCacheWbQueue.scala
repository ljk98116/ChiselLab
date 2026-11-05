package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class DCacheWbQueue(size: Int)(implicit p: Parameters) extends Module {
    // single way sram ports
    val readPortNum = p(LDU_NUM)
    val writePortNum = p(STU_NUM)
    val bankNum = writePortNum + readPortNum
    // use writePortNum as bankNum
    // copy readPortNum within a bank
    val bankBits = log2Ceil(bankNum)
    val perBankSize = size / bankNum
    val ptrWidth = log2Ceil(size)

    val io = IO(new Bundle {
        val dcache_wb_refill_reqs = Input(Vec(bankNum, new DCacheWriteBackReq))
        // from dcache refiller
        val deqEnable = Input(Bool())
        val dcache_wb_refill_buffer_enq_ready = Output(Bool())
        val dcache_wb_refill_deq = Output(new DCacheWriteBackReq)
    })

    val banks = Seq.fill(bankNum)(
        RegInit(VecInit(
            Seq.fill(perBankSize)(0.U.asTypeOf(new DCacheWriteBackReq))
        ))
    )

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))
    val freeCount = RegInit(size.U((ptrWidth + 1).W))

    val dcache_wb_prefix_sums = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(bankBits.W))
    ))

    val dcache_wb_enqRes = WireInit(VecInit(
        Seq.fill(bankNum)(0.U.asTypeOf(new DCacheWriteBackReq))
    )) 

    dcache_wb_prefix_sums(0) := 0.U
    for(i <- 1 until bankNum) {
        dcache_wb_prefix_sums(i) := PopCount((0 until i - 1).map(j => io.dcache_wb_refill_reqs(j).valid))
    }

    for(i <- 0 until bankNum) {
        when(io.dcache_wb_refill_reqs(i).valid) {
            dcache_wb_enqRes(dcache_wb_prefix_sums(i)) := io.dcache_wb_refill_reqs(i)
        }
    }

    val writeCount = PopCount((0 until bankNum).map(i => dcache_wb_enqRes(i).valid))

    io.dcache_wb_refill_buffer_enq_ready := writeCount < freeCount

    freeCount := Mux(io.dcache_wb_refill_buffer_enq_ready, freeCount - writeCount, freeCount)

    for(i <- 0 until bankNum) {
        val idx = tailPtr + i.U
        val bankId = idx(bankBits - 1, 0)
        val bankRow = idx(ptrWidth - 1, bankBits)
        for(b <- 0 until bankNum) {
            when(b.U === bankId && dcache_wb_enqRes(i).valid) {
                banks(b)(bankRow) := dcache_wb_enqRes(i)
            }
        }
    }

    val headBankId = headPtr(bankBits - 1, 0)
    val headBankRow = headPtr(ptrWidth - 1, bankBits)

    val canDeq = (headPtr =/= tailPtr) && io.deqEnable
    io.dcache_wb_refill_deq := 0.U.asTypeOf(new DCacheWriteBackReq)
    for(b <- 0 until bankNum) {
        when(b.U === headBankId && canDeq) {
            io.dcache_wb_refill_deq := banks(b)(headBankRow)
        }
    }

    headPtr := headPtr + canDeq.asUInt
    tailPtr := 
        Mux(
            io.dcache_wb_refill_buffer_enq_ready, 
            tailPtr + writeCount, 
            tailPtr
        )
    
}