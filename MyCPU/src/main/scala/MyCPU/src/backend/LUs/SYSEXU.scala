package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class SYSEXU(implicit p : Parameters) extends Module {
    val io = IO(new Bundle {
        val flush = Input(Bool())
        val stall_from_backpipe = Input(Bool())
        val sys_item = Input(new SYSEXUInputInfo)
        // csr io
        val csr_read_req = Output(new CSRReadReq)
        val csr_read_resp = Input(new CSREntry)
        val csr_write_req = Output(new CSRWriteReq)

        val result = Output(new SysResult)  
    })    

    val result = WireInit(0.U.asTypeOf(new SysResult))
    val csr_id = WireInit(0.U(12.W))
    val op1 = io.sys_item.ps1_data
    val op2 = io.sys_item.ps2_data

    csr_id := Mux(io.flush || io.stall_from_backpipe, 0.U, io.sys_item.imm)

    io.csr_read_req.valid := false.B
    io.csr_read_req.csr_id := 0.U

    io.csr_write_req.valid := false.B
    io.csr_write_req.csr_id := 0.U
    io.csr_write_req.value := 0.U

    // to do, add impls
    switch(io.sys_item.funct3) {
        is(Funct3Val.CSRRW) {
            io.csr_read_req.valid := io.sys_item.valid
            io.csr_read_req.csr_id := csr_id

            result.result := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value,
                0.U
            )
            
            io.csr_write_req.valid := io.sys_item.valid
            io.csr_write_req.csr_id := csr_id
            io.csr_write_req.value := op1
        }
        is(Funct3Val.CSRRS) {
            io.csr_read_req.valid := io.sys_item.valid
            io.csr_read_req.csr_id := csr_id

            result.result := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value,
                0.U
            )

            io.csr_write_req.valid := io.sys_item.valid
            io.csr_write_req.csr_id := csr_id
            io.csr_write_req.value := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value | op1,
                0.U
            )            
        }
        is(Funct3Val.CSRRC) {
            io.csr_read_req.valid := io.sys_item.valid
            io.csr_read_req.csr_id := csr_id

            result.result := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value,
                0.U
            )

            io.csr_write_req.valid := io.sys_item.valid
            io.csr_write_req.csr_id := csr_id
            io.csr_write_req.value := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value & ~op1,
                0.U
            )            
        }
        is(Funct3Val.CSRRWI) {
            io.csr_read_req.valid := io.sys_item.valid
            io.csr_read_req.csr_id := csr_id

            result.result := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value,
                0.U
            )
            
            io.csr_write_req.valid := io.sys_item.valid
            io.csr_write_req.csr_id := csr_id
            io.csr_write_req.value := io.sys_item.rs1
        }
        is(Funct3Val.CSRRSI) {
            io.csr_read_req.valid := io.sys_item.valid
            io.csr_read_req.csr_id := csr_id

            result.result := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value,
                0.U
            )

            io.csr_write_req.valid := io.sys_item.valid && (io.sys_item.rs1 =/= 0.U)
            io.csr_write_req.csr_id := csr_id
            io.csr_write_req.value := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value | io.sys_item.rs1,
                0.U
            )            
        }
        is(Funct3Val.CSRRCI) {
            io.csr_read_req.valid := io.sys_item.valid
            io.csr_read_req.csr_id := csr_id

            result.result := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value,
                0.U
            )

            io.csr_write_req.valid := io.sys_item.valid && (io.sys_item.rs1 =/= 0.U)
            io.csr_write_req.csr_id := csr_id
            io.csr_write_req.value := Mux(
                io.csr_read_resp.valid, 
                io.csr_read_resp.value & ~io.sys_item.rs1,
                0.U
            )            
        }                
    }

    result.valid := io.sys_item.valid
    result.HasRd := io.sys_item.HasRd
    result.pd := io.sys_item.pd
    result.robLoc := io.sys_item.robLoc
    result.flush_pc := 0.U
    result.hasPredErr := false.B
    result.FTQId := io.sys_item.FTQId
    
    io.result := result
}

