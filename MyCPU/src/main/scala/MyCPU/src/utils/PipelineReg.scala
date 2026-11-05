package MyCPU.utils

import chisel3._
import chisel3.util._

import MyCPU.config._
import MyCPU.io._
import MyCPU.frontend.BPU._
import MyCPU.frontend.BPU.predictors._
import org.chipsalliance.cde.config._

object PipeReg {
    def apply[T <: Data](
        data:  T,
        stall: Bool = false.B,
        flush: Bool = false.B
    ): T = {
        // 用 0.U.asTypeOf(data) 做类型化初值，别用 getWidth
        val init = 0.U.asTypeOf(data)
        val reg  = RegInit(init)
        when(flush) {
            reg := init
        }.elsewhen(!stall) {
            reg := data           // aggregate 直接赋值，不要走 asUInt
        }
        reg                       // 直接返回 reg，不要 Wire
    }
}