package MyCPU.cache

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// do not do merge, write to dcache  
class DCacheWriteQueue(size: Int)(implicit p: Parameters) extends Module {
    // single way sram ports
    val writePortNum = p(STU_NUM)
    val bankNum = writePortNum
    // use writePortNum as bankNum
    // copy readPortNum within a bank
    val bankBits = log2Ceil(bankNum)
    val perBankSize = size / bankNum
    val ptrWidth = log2Ceil(size)

    val io = IO(new Bundle {
        val flush = Input(Bool())
        // from mem5, when store hit
        val mem5_wb_buffer_enq = Input(Vec(bankNum, new DCacheWriteReq))
        val mem5_wb_buffer_enqReady = Output(Bool())
        val deq = Output(new DCacheWriteReq)
    })

    val banks = Seq.fill(bankNum)(
        RegInit(VecInit(
            Seq.fill(perBankSize)(0.U.asTypeOf(new DCacheWriteReq))
        ))
    )

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))
    val freeCount = RegInit(size.U((ptrWidth + 1).W))

    val mem5_prefix_sums = WireInit(VecInit(
        Seq.fill(bankNum)(0.U(bankBits.W))
    ))

    val mem5_enqRes = WireInit(VecInit(
        Seq.fill(bankNum)(0.U.asTypeOf(new DCacheWriteReq))
    )) 

    mem5_prefix_sums(0) := 0.U
    for(i <- 1 until bankNum) {
        mem5_prefix_sums(i) := PopCount((0 until i - 1).map(j => io.mem5_wb_buffer_enq(j).valid))
    }

    for(i <- 0 until bankNum) {
        when(io.mem5_wb_buffer_enq(i).valid) {
            mem5_enqRes(mem5_prefix_sums(i)) := io.mem5_wb_buffer_enq(i)
        }
    }

    val writeCount = PopCount((0 until bankNum).map(i => mem5_enqRes(i).valid))

    io.mem5_wb_buffer_enqReady := writeCount < freeCount

    freeCount := Mux(io.mem5_wb_buffer_enqReady, freeCount - writeCount, freeCount)

    for(i <- 0 until bankNum) {
        val idx = tailPtr + i.U
        val bankId = idx(bankBits - 1, 0)
        val bankRow = idx(ptrWidth - 1, bankBits)
        for(b <- 0 until bankNum) {
            when(b.U === bankId && mem5_enqRes(i).valid) {
                banks(b)(bankRow) := mem5_enqRes(i)
            }
        }
    }

    val headBankId = headPtr(bankBits - 1, 0)
    val headBankRow = headPtr(ptrWidth - 1, bankBits)

    val canDeq = (headPtr =/= tailPtr)
    io.deq := 0.U.asTypeOf(new DCacheWriteReq)
    for(b <- 0 until bankNum) {
        when(b.U === headBankId && canDeq) {
            io.deq := banks(b)(headBankRow)
        }
    }

    headPtr := Mux(
        io.flush, 
        0.U,
        headPtr + canDeq.asUInt
    )

    tailPtr := Mux(
        io.flush,
        0.U,
        Mux(
            io.mem5_wb_buffer_enqReady, 
            tailPtr + writeCount, 
            tailPtr
        )
    )
}