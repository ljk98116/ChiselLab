import "DPI-C" function void csr_sync(
  input int hart_id,
  input int csr_num,
  input int csr_ids[],
  input bit [63:0] csr_values[]
);

module csr_sync_impl #(
  parameter int hart_id = 0,
  parameter int csr_id_width = 12
) (
  input logic io_clock,
  input logic io_reset,
  input logic [(1 << csr_id_width)-1:0][0: 0] io_csr_valids,
  input logic [(1 << csr_id_width)-1:0][63:0] io_csr_values
);

  always @(posedge io_clock) begin
    int csr_ids_arr[(1 << csr_id_width)];
    bit [63:0] csr_values_arr[(1 << csr_id_width)];

    if (!io_reset) begin
      for (int i = 0; i < (1 << csr_id_width); i++) begin
        csr_ids_arr[i] = i;
        csr_values_arr[i] = io_csr_values[i];
      end
      csr_sync(hart_id, (1 << csr_id_width), csr_ids_arr, csr_values_arr);
    end
  end
endmodule