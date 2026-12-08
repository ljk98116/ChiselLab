package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

// alloc free Id of the issue queue
// read req, mask as 011 or 001, not have 101
// NWMR Queue(ALU Bank Num Write, FETCH_WIDTH Read)
class ALUIQFreeIdBuffer(implicit p: Parameters) extends Module {
    val totalSize   = p(ALUIQ_SIZE)
    val ptrWidth    = log2Ceil(totalSize)
    val perBankSize = totalSize / p(ALU_NUM)
    val bankBits    = log2Ceil(p(ALU_NUM))

    val io = IO(new Bundle {
        val flush     = Input(Bool())
        val stalls    = Input(Vec(p(ALU_NUM), Bool()))
        val allocReq  = Input(Vec(p(FETCH_WIDTH), Bool()))
        val allocResp = Output(Vec(p(FETCH_WIDTH), UInt(ptrWidth.W)))
        // select stage
        val writeReq = Input(Vec(p(ALU_NUM), new ALUIQFreeIdBufferWriteReq))
        val deqReady = Output(Bool())
    })

    // ---------------- state ----------------
    // headPtr: next slot to read (allocate out)
    // tailPtr: last slot written; next write goes to tailPtr+1
    // 初始: head=0, tail=totalSize-1, buffer 全初始化 => 池子是满的 (所有 id 都 free)
    val headPtr   = RegInit(0.U(ptrWidth.W))
    val tailPtr   = RegInit((totalSize - 1).U(ptrWidth.W))
    // 用计数器跟踪 free id 数量, 避免用 head/tail 推断 (full 和 empty 的 mod 表示相同)
    val freeCount = RegInit(totalSize.U((ptrWidth + 1).W))

    val buffer = RegInit(VecInit(
        Seq.tabulate(p(ALU_NUM))(
            b => VecInit(Seq.tabulate(perBankSize)(
                i => (b + i * p(ALU_NUM)).U(ptrWidth.W)
            ))
        )
    ))

    // ---------------- write (release back) ----------------
    // writeReq 的 valid 来自 ALUIQ 的 issueEnable, 已经隐含 !stall 检查,
    // 因此直接使用 io.writeReq 即可 (不需要 PipeReg + stall mask)
    val writeValidVec = VecInit(io.writeReq.map(_.valid))
    val writeCount    = PopCount(writeValidVec)

    // write prefix sum: 每个 write port 写到 tailPtr+1, +2, ...
    val writePrefixWidth = log2Ceil(p(ALU_NUM) + 1)
    val writePrefixSum = WireInit(VecInit(
        Seq.fill(p(ALU_NUM))(0.U(writePrefixWidth.W))
    ))
    writePrefixSum(0) := 0.U
    for (i <- 1 until p(ALU_NUM)) {
        writePrefixSum(i) := writePrefixSum(i - 1) + writeValidVec(i - 1)
    }

    for (i <- 0 until p(ALU_NUM)) {
        val writeIdx  = tailPtr + 1.U + writePrefixSum(i)
        val writeBank = writeIdx(bankBits - 1, 0)
        val writeRow  = writeIdx(ptrWidth - 1, bankBits)

        when(writeValidVec(i)) {
            for (b <- 0 until p(ALU_NUM)) {
                when(b.U === writeBank) {
                    buffer(b)(writeRow) := io.writeReq(i).id
                }
            }
        }
    }

    // ---------------- read (allocate out) ----------------
    // 用 prefix sum 压缩 gap: 只有 allocReq=true 的 lane 才占用 headPtr 之后的连续位置
    val readPrefixWidth = log2Ceil(p(FETCH_WIDTH) + 1)
    val allocPrefixSum = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(readPrefixWidth.W))
    ))
    allocPrefixSum(0) := 0.U
    for (i <- 1 until p(FETCH_WIDTH)) {
        allocPrefixSum(i) := allocPrefixSum(i - 1) + io.allocReq(i - 1)
    }
    val readCount = PopCount(io.allocReq)

    // deqReady: 池子里的 free id 数量是否够本轮所有 allocReq
    io.deqReady := freeCount >= readCount

    // 每 lane 是否可读
    val readAbleVec = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(false.B)
    ))
    for (i <- 0 until p(FETCH_WIDTH)) {
        readAbleVec(i) := io.allocReq(i) && (allocPrefixSum(i) < freeCount)
    }

    // 每个 lane 从 headPtr + allocPrefixSum(i) 读取 (压缩分配, 不浪费位置)
    val readData = WireInit(VecInit(
        Seq.fill(p(FETCH_WIDTH))(0.U(ptrWidth.W))
    ))
    for (i <- 0 until p(FETCH_WIDTH)) {
        val rd_idx  = headPtr + allocPrefixSum(i)
        val rd_bank = rd_idx(bankBits - 1, 0)
        val rd_row  = rd_idx(ptrWidth - 1, bankBits)

        readData(i) := Mux(
            readAbleVec(i),
            Mux1H(Seq.tabulate(p(ALU_NUM))(
                b => (b.U === rd_bank) -> buffer(b)(rd_row)
            )),
            0.U
        )
        io.allocResp(i) := readData(i)
    }

    // ---------------- state update ----------------
    when(io.flush) {
        for (b <- 0 until p(ALU_NUM)) {
            for (i <- 0 until perBankSize) {
                buffer(b)(i.U) := (b + i * p(ALU_NUM)).U(ptrWidth.W)
            }
        }
        headPtr   := 0.U
        tailPtr   := (totalSize - 1).U
        freeCount := totalSize.U
    }.otherwise {
        headPtr   := headPtr + readCount
        tailPtr   := tailPtr + writeCount
        freeCount := freeCount - readCount + writeCount
    }
}