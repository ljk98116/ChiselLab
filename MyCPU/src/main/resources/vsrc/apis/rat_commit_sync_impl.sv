import "DPI-C" function void rat_commit_sync(
  input int hart_id,
  input int areg_num,
  input int valids[],
  input shortint pds[],
);

module rat_commit_sync_impl #(
  parameter int areg_id_width = 5,
  parameter int preg_id_width = 7,
  parameter int hart_id = 0
) (
  input logic io_clock,
  input logic io_reset,
  input logic [(1 << areg_id_width)-1:0][0: 0] io_rat_commit_valids,
  input logic [(1 << areg_id_width)-1:0][preg_id_width-1:0] io_rat_commit_values
);

  always @(posedge io_clock) begin
    int valids_arr[(1 << areg_id_width)];
    shortint pds_arr[(1 << areg_id_width)];

    if (!io_reset) begin
      for (int i = 0; i < (1 << areg_id_width); i++) begin
        valids_arr[i] = {31'b0, io_rat_commit_valids[i]};
        pds_arr[i]    = {{(16 - preg_id_width){1'b0}}, io_rat_commit_values[i]};
      end
      rat_commit_sync(hart_id, (1 << areg_id_width), valids_arr, pds_arr);
    end
  end
endmodule