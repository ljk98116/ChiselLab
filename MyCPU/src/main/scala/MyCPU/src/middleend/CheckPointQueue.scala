package MyCPU.middleend

import chisel3._
import chisel3.util._
import chisel3.util.experimental.decode._

import org.chipsalliance.cde.config._
import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// recv commit flush to choose which one to deq to freeRegIdBuffer, deq other checkpoints
// recv rename2 checkpoints to enq
class CheckPointQueue(size: Int)(implicit p: Parameters) extends Module {
    val io = IO(new Bundle {
        val commit_redirect = Input(new CommitUpdateInfo)
        val commit1_has_checkpoint = Input(Bool())
        val enq = Input(Vec(p(FETCH_WIDTH), new CheckPointInfo))
        val deq = Output(new CheckPointInfo)
    })

    val perBankSize = size / p(FETCH_WIDTH)
    val ptrWidth = log2Ceil(perBankSize)

    val queues = Seq.tabulate(p(FETCH_WIDTH))(
        b => Module(new LUTRAMImpl(perBankSize, new CheckPointInfo, "CheckPointQueueBank_" + b.toString()))
    )

    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))

    val enqValid = WireInit(false.B)
    enqValid := io.enq.map(_.valid).reduce(_||_)

    for(b <- 0 until p(FETCH_WIDTH)) {
        queues(b).io.en := !(reset.asBool)
        queues(b).io.raddr := headPtr

        queues(b).io.wen := false.B
        queues(b).io.waddr := 0.U
        queues(b).io.wdata := 0.U
        queues(b).io.mask := ~(0.U)(io.enq(b).getWidth.W)
        
        when(enqValid && !io.commit_redirect.flush && io.enq(b).valid) {
            queues(b).io.wen := true.B
            queues(b).io.waddr := tailPtr
            queues(b).io.wdata := io.enq(b).asUInt
        }
    }

    headPtr := Mux(io.commit_redirect.flush, 0.U, headPtr + io.commit1_has_checkpoint)
    tailPtr := Mux(io.commit_redirect.flush, 0.U, tailPtr + enqValid)

    val deq = WireInit(0.U.asTypeOf(new CheckPointInfo))

    for(b <- 0 until p(FETCH_WIDTH)) {
        when(io.commit_redirect.flush && io.commit_redirect.redirectIdx === b.U && io.commit1_has_checkpoint) {
            deq := queues(b).io.rdata.asTypeOf(new CheckPointInfo)
        }
    }

    io.deq := deq
}