package MyCPU.utils

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class AXI4Sram (
    depth: Int,
    addrWidth: Int,
    dataWidth: Int,
    idWidth: Int
)(implicit p: Parameters) extends Module {
    val io = IO(new Bundle {
        val axi4_slave = Flipped(new AXI4(addrWidth, dataWidth, idWidth))
    })

    val writeAddr = Reg(UInt(addrWidth.W))
    val writeLen  = Reg(UInt(8.W))
    val writeCnt  = RegInit(0.U(8.W))
    val writeId   = Reg(UInt(idWidth.W))

    val readAddr = Reg(UInt(addrWidth.W))
    val readLen  = Reg(UInt(8.W))
    val readCnt  = RegInit(0.U(8.W))
    val readId   = Reg(UInt(idWidth.W))

    val beatBytes = (dataWidth/8).U 
    val beatOffset = log2Ceil(dataWidth/8) 
      
    val mem = Module(new MemoryImpl(depth, UInt(dataWidth.W), "dut_memory"))
    // AW
    io.axi4_slave.aw.ready := true.B

    when(io.axi4_slave.aw.fire) {
        writeAddr := io.axi4_slave.aw.bits.addr
        writeLen  := io.axi4_slave.aw.bits.len
        writeCnt  := 0.U
        writeId   := io.axi4_slave.aw.bits.id
    }

    // W
    io.axi4_slave.w.ready := true.B

    mem.io.wen := false.B
    mem.io.waddr := 0.U
    mem.io.wdata := 0.U
    mem.io.len := beatBytes
    mem.io.en := false.B
    mem.io.raddr := 0.U

    when(io.axi4_slave.w.fire) {
        mem.io.wen := true.B
        mem.io.waddr := writeAddr
        mem.io.wdata := io.axi4_slave.w.bits.data
        mem.io.len := beatBytes
        writeAddr := writeAddr + beatBytes
        writeCnt := writeCnt + 1.U
    }

    // B after write, pull up valid
    io.axi4_slave.b.valid := RegNext(io.axi4_slave.w.fire && io.axi4_slave.w.bits.last)

    io.axi4_slave.b.bits.id := writeId
    io.axi4_slave.b.bits.resp := 0.U

    // AR
    io.axi4_slave.ar.ready := true.B

    when(io.axi4_slave.ar.fire) {
        readAddr := io.axi4_slave.ar.bits.addr
        readLen  := io.axi4_slave.ar.bits.len
        readCnt  := 0.U
        readId   := io.axi4_slave.ar.bits.id
    }

    // R
    mem.io.raddr := readAddr

    val rdata = mem.io.rdata
    
    io.axi4_slave.r.valid := true.B

    io.axi4_slave.r.bits.id := readId
    io.axi4_slave.r.bits.data := rdata
    io.axi4_slave.r.bits.resp := 0.U
    io.axi4_slave.r.bits.last := readCnt === readLen

    val en = RegInit(false.B)
    when(io.axi4_slave.ar.fire || io.axi4_slave.w.fire) {
        en := true.B
    }.elsewhen(
        (io.axi4_slave.r.fire && io.axi4_slave.r.bits.last) ||
        (io.axi4_slave.b.fire)
    ) {
        en := false.B
    }

    mem.io.en := en

    when(io.axi4_slave.r.fire) {
        readAddr := readAddr + beatBytes
        readCnt := readCnt + 1.U
    }                
}