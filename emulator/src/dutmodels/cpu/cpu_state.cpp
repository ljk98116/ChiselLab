#include <dutmodels/cpu/cpu_state.hpp>

namespace emulator {
  enum class CSRID : int32_t {
    stvec = 0x105,
    satp = 0x180,

    mstatus = 0x300,
    medeleg = 0x302,
    mideleg = 0x303,
    mie = 0x304,
    mtvec = 0x305,

    mepc = 0x341,
    mcause = 0x342,

    pmpcfg0 = 0x3A0,
    pmpaddr0 = 0x3B0,

    mnstatus = 0x744,

    mhartid = 0xF14,
  };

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