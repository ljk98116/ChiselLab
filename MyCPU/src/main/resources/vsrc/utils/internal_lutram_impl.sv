module internal_lutram_impl #(
  parameter string name = "",      // 添加类型 string
  parameter int idx_width = 1,     // 添加类型 int
  parameter int data_width = 1,
  parameter int depth = 1          // 添加类型 int
) (
  input logic io_clock,
  input logic io_reset,
  input logic io_en,
  input logic io_wen,
  input logic [idx_width - 1: 0] io_raddr,
  input logic [idx_width - 1: 0] io_waddr,
  input logic [data_width - 1: 0] io_mask,
  input logic [data_width - 1: 0] io_wdata,
  output logic [data_width - 1: 0] io_rdata
);

// `ifdef SIMFLAG
//   initial begin
//     lutram_register(0, name, data_width, 0, depth);
//   end
//   always @(posedge io_clock) begin
//     if(!io_reset && io_en && io_wen) begin
//       lutram_write(0, name, io_waddr, io_mask, io_wdata);
//     end
//   end
//   always_comb begin
//     io_rdata = '0;
//     if(io_en) begin
//       lutram_read(0, name, io_raddr, io_mask, io_rdata);
//     end
//   end
// `else
  reg [data_width - 1: 0] lutram [0: depth - 1];
  integer i;   // 将循环变量移出 always 块
  always @(posedge io_clock) begin
    if(io_reset) begin
        for(i = 0; i < depth; i = i + 1) begin
          lutram[i] = 0;
        end        
    end
    else if(io_en && io_wen) begin
      lutram[io_waddr] <= 
        (lutram[io_waddr] & ~io_mask) | (io_wdata & io_mask);
    end
  end
  assign io_rdata = lutram[io_raddr];
// `endif

endmodule