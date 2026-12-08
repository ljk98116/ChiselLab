import "DPI-C" function void commit(
  input int hart_id,
  input int allow_commit,
  input int fetch_width,
  input int valids[],
  input int hasrds[],
  input bit [63:0] pcs[],
  input int rds[],
  input bit [63:0] results[]
);

module commit_api_impl #(
  parameter int addr_width    = 32,
  parameter int areg_id_width = 5,
  parameter int data_width    = 7,
  parameter int fetch_width   = 4,
  parameter int hart_id       = 0
) (
  input logic io_clock,
  input logic io_reset,
  input logic io_allow_commit,
  input logic [fetch_width-1:0] io_valids,
  input logic [fetch_width-1:0] io_hasrds,
  input logic [fetch_width-1:0][addr_width-1:0]    io_pcs,
  input logic [fetch_width-1:0][areg_id_width-1:0] io_rds,
  input logic [fetch_width-1:0][data_width-1:0]    io_results
);

  // ---- 数组必须在模块级声明，两个块共用 ----
  int         valids_arr  [fetch_width];
  int         hasrds_arr  [fetch_width];
  bit [63:0]  pcs_arr     [fetch_width];
  int         rds_arr     [fetch_width];
  bit [63:0]  results_arr [fetch_width];

  // ---- 组合逻辑：只负责打包数据，不做 commit ----
  always_comb begin
    for (int i = 0; i < fetch_width; i++) begin
      valids_arr[i]  = int'(io_valids[i]);
      hasrds_arr[i]  = int'(io_hasrds[i]);
      pcs_arr[i]     = {{(64-addr_width){1'b0}},    io_pcs[i]};
      rds_arr[i]     = int'({{(32-areg_id_width){1'b0}}, io_rds[i]});
      results_arr[i] = {{(64-data_width){1'b0}},    io_results[i]};
    end
  end

  // ---- 时序逻辑：每个上升沿最多触发一次 commit ----
  always_ff @(posedge io_clock) begin
    if (!io_reset) begin
      commit(hart_id, io_allow_commit, fetch_width,
             valids_arr, hasrds_arr,
             pcs_arr, rds_arr, results_arr);
    end
  end

endmodule