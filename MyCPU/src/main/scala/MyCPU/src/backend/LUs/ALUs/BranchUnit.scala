package MyCPU.backend

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config._

import MyCPU.config._
import MyCPU.io._
import MyCPU.utils._

class BranchUnit(implicit p: Parameters) extends Module {
    val io = IO(new Bundle {
        val branch_inputs = Input(new BranchUnitInputInfo)
        val result = Output(UInt(p(DATA_WIDTH).W))    
        val br_jump = Output(Bool())
        val br_target = Output(UInt(p(ADDR_WIDTH).W))            
    })

    val br_jump = WireInit(false.B)
    val br_target = WireInit(0.U(p(DATA_WIDTH).W))

    val sign_bits = WireInit(0.U(2.W))
    val less_than = WireInit(false.B)

    sign_bits := Cat(
        io.branch_inputs.data1(p(DATA_WIDTH)-1), 
        io.branch_inputs.data2(p(DATA_WIDTH)-1)
    )

    switch(sign_bits) {
        is("b00".U, "b11".U) {
            less_than := io.branch_inputs.data1(p(DATA_WIDTH) - 2, 0) < 
                io.branch_inputs.data2(p(DATA_WIDTH) - 2, 0)
        }
        is("b01".U) {
            less_than := false.B
        }
        is("b10".U) {
            less_than := true.B
        }
    }

    br_jump := false.B
    switch(io.branch_inputs.funct3) {
        is(Funct3Val.BEQ) {
            br_jump := (io.branch_inputs.data1 === io.branch_inputs.data2) && io.branch_inputs.valid
        }
        is(Funct3Val.BNE) {
            br_jump := io.branch_inputs.data1 =/= io.branch_inputs.data2 && io.branch_inputs.valid            
        }
        is(Funct3Val.BLT) {
            br_jump := less_than && io.branch_inputs.valid             
        }
        is(Funct3Val.BGE) {
            br_jump := !less_than && io.branch_inputs.valid
        }
        is(Funct3Val.BLTU) {
            br_jump := io.branch_inputs.data1 < io.branch_inputs.data2 && io.branch_inputs.valid
        }
        is(Funct3Val.BGEU) {
            br_jump := !(io.branch_inputs.data1 < io.branch_inputs.data2) && io.branch_inputs.valid
        }
    }

    if(p(ADDR_WIDTH) == 32) {
        br_target := Mux(
            br_jump || io.branch_inputs.is_jal || io.branch_inputs.is_jalr, 
            Mux(io.branch_inputs.is_jalr, io.branch_inputs.data1, io.branch_inputs.pc) + 
                io.branch_inputs.imm, 
            io.branch_inputs.pc + 4.U
        )
    }
    else {
        br_target := Mux(
            br_jump || io.branch_inputs.is_jal || io.branch_inputs.is_jalr, 
            Mux(io.branch_inputs.is_jalr, io.branch_inputs.data1, io.branch_inputs.pc) + 
                Cat(Fill(32, io.branch_inputs.imm(31)), io.branch_inputs.imm(31, 0)), 
            io.branch_inputs.pc + 4.U
        )        
    }

    io.br_jump := br_jump
    io.br_target := br_target    
    io.result := Mux(io.branch_inputs.is_jal || io.branch_inputs.is_jalr, io.branch_inputs.pc + 4.U, 0.U)
}
