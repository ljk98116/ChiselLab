package MyCPU.utils

import chisel3._
import chisel3.util._
import MyCPU.io._

class MultiPortQueueNW1R[T <: Data](size: Int, nWritePorts: Int, name: String, gen: T) extends Module {
    val io = IO(new Bundle {
        val flush = Input(Bool())
        val enq = Input(Vec(nWritePorts, gen))
        val enqValid = Input(Vec(nWritePorts, Bool()))
        val enqReady = Output(Bool())
        val deq = Output(gen)
        val deqValid = Input(Bool())
        val deqReady = Output(Bool())
    })

    val ptrWidth = log2Ceil(size)
    val bankBits = log2Ceil(nWritePorts)
    val perBankSize = size / nWritePorts

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))
    // FIX Bug2: 用独立计数器, 区分 full vs empty
    val count = RegInit(0.U((ptrWidth + 1).W))

    val writeCount = PopCount(io.enqValid)

    val headPtrBank = headPtr(bankBits - 1, 0)
    val headPtrRow = headPtr(ptrWidth - 1, bankBits)

    val banks = Seq.tabulate(nWritePorts) {
        b => Module(new LUTRAMImpl(perBankSize, gen, name + "_" + b.toString()))
    }

    io.enqReady := (count + writeCount) <= size.U
    io.deqReady := count =/= 0.U

    val actualWriteCount = Mux(io.enqReady, writeCount, 0.U)
    val actualDeq        = io.deqReady && io.deqValid

    for(b <- 0 until nWritePorts) {
        banks(b).io.wen := false.B
        banks(b).io.waddr := 0.U
        banks(b).io.wdata := 0.U
        banks(b).io.mask := ~(0.U)(gen.getWidth.W)
    }

    for(i <- 0 until nWritePorts) {
        val wr_index = tailPtr + i.U
        val wr_bank = wr_index(bankBits - 1, 0)
        val wr_row = wr_index(ptrWidth - 1, bankBits)

        for(b <- 0 until nWritePorts) {
            when(b.U === wr_bank && io.enqReady && io.enqValid(i)) {
                banks(b).io.wen := true.B
                banks(b).io.waddr := wr_row
                banks(b).io.wdata := io.enq(i).asUInt
            }
        }
    }

    val readVec = Wire(Vec(nWritePorts, gen))

    for(i <- 0 until nWritePorts) {
        banks(i).io.en := true.B
        banks(i).io.raddr := headPtrRow
        readVec(i) := banks(i).io.rdata.asTypeOf(gen)
    }

    io.deq := Mux(io.deqValid, readVec(headPtrBank), 0.U.asTypeOf(gen))

    // FIX Bug1: headPtr/tailPtr 前进都用 actual 值, 不再无条件加 writeCount
    headPtr := Mux(io.flush, 0.U, headPtr + actualDeq.asUInt)
    tailPtr := Mux(io.flush, 0.U, tailPtr + actualWriteCount)
    count   := Mux(io.flush, 0.U, count - actualDeq.asUInt + actualWriteCount)
}