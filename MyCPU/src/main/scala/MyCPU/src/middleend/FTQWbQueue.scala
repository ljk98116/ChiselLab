package MyCPU.middleend

import chisel3._
import chisel3.util._

import MyCPU.config._
import MyCPU.io._
import org.chipsalliance.cde.config._
import MyCPU.utils._

// use RR to choose banks to wb
class FTQWbQueue(implicit p: Parameters) extends Module {
  val bankNum = p(FETCH_WIDTH)
  val bankBits = log2Ceil(bankNum)
  val queueSize = 4
  val ptrWidth = log2Ceil(queueSize)

  val io = IO(new Bundle {
    val flush = Input(Bool())
    val aluResult = Input(Vec(p(ALU_NUM), new ALUResult))
    val ftq_alu_stalls = Output(Vec(p(ALU_NUM), Bool()))
    val wb_aluResult = Output(Vec(p(FETCH_WIDTH), new ALUResult))
  })

  val waitQueues = Seq.tabulate(p(ALU_NUM))(
    b => Module(new LUTRAMImpl(queueSize, new ALUResult, "FTQWbQueueBank" + b.toString))
  )

  val deqs = WireInit(VecInit(
    Seq.fill(p(ALU_NUM))(0.U.asTypeOf(new ALUResult))
  ))

  for(b <- 0 until p(ALU_NUM)) {
    val headPtr = RegInit(0.U(ptrWidth.W))
    val tailPtr = RegInit(0.U(ptrWidth.W))

    waitQueues(b).io.en := !(reset.asBool)
    waitQueues(b).io.raddr := headPtr
    waitQueues(b).io.wen := false.B
    waitQueues(b).io.waddr := 0.U
    waitQueues(b).io.wdata := 0.U
    waitQueues(b).io.mask := ~(0.U)(io.aluResult(b).getWidth.W)
    
    deqs(b) := Mux(headPtr =/= tailPtr, 
      waitQueues(b).io.rdata.asTypeOf(new ALUResult),
      0.U.asTypeOf(new ALUResult)
    )

    io.ftq_alu_stalls(b) := (tailPtr + 1.U) === headPtr

    when(!io.ftq_alu_stalls(b) && io.aluResult(b).valid) {
      waitQueues(b).io.wen := true.B
      waitQueues(b).io.waddr := tailPtr
      waitQueues(b).io.wdata := io.aluResult(b).asUInt
    }

    headPtr := Mux(io.flush, 0.U, headPtr + !io.ftq_alu_stalls(b).asUInt)
    tailPtr := Mux(io.flush, 0.U, tailPtr + (!io.ftq_alu_stalls(b) && io.aluResult(b).valid).asUInt)
  }

  for(b <- 0 until bankNum) {
    val rrCnt = RegInit(0.U(log2Ceil(p(ALU_NUM)).W))
    val deqFTQIds = deqs.map(_.FTQId)
    val deqValids = deqs.map(_.valid)

    val bankHitMask = VecInit((0 until p(ALU_NUM)).map(
      i => deqFTQIds(i) === b.U && deqValids(i)
    ))

    val rrBankHitMask = (bankHitMask.asUInt >> rrCnt) | ((bankHitMask.asUInt & ((1.U << rrCnt) - 1.U)) << (p(ALU_NUM).U - rrCnt))
    val hasBankHit = bankHitMask.asUInt.orR
    val rrBankHitIndex = (PriorityEncoder(rrBankHitMask) +& rrCnt)(log2Ceil(p(ALU_NUM)) - 1, 0)

    io.wb_aluResult(b) := Mux(hasBankHit, deqs(rrBankHitIndex), 0.U.asTypeOf(new ALUResult))

    rrCnt := Mux(hasBankHit, rrCnt + 1.U, 0.U)    
  }
}