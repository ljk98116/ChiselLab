#include <dutmodels/cpu/cpu_state.hpp>

namespace emulator {
  std::vector<CSRID> supported_csr_ids = {
    CSRID::stvec,
    CSRID::satp,

    CSRID::mstatus,
    CSRID::medeleg,
    CSRID::mideleg,
    CSRID::mie,
    CSRID::mtvec,

    CSRID::mepc,
    CSRID::mcause,

    CSRID::pmpcfg0,
    CSRID::pmpaddr0,
    CSRID::mnstatus,
    CSRID::mhartid
  };

  size_t commit_nums[MAX_HART_ID + 1];
  unsigned long long commit_pcs[MAX_HART_ID + 1][MAX_FETCH_WIDTH];
  unsigned long long dut_gprs[MAX_HART_ID + 1][32];
  std::vector<uint8_t> dut_memory;
  std::vector<ElfSymInfo> dut_symtab;
  std::vector<ElfSymInfo> dut_dynsymtab;

  std::unordered_map<size_t, unsigned long long> csrs[MAX_HART_ID + 1];
  std::deque<InstInfo> itrace, mtrace, ftrace;
}