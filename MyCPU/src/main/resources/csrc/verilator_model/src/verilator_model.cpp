#include <verilator_model.hpp>
#include <dpic.hpp>
#include <cassert>

#include <verilated.h>
#ifdef SIMFLAG
#include <verilated_fst_c.h>
#endif
#include <bits/ranges_base.h>

#include "VL1Core.h"
#include <iostream>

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

class MyCPUTester {
  public:
    explicit MyCPUTester(int argc, const char **argv, const char *fst_file)
        : tm(0), period(0) {
    #ifdef SIMFLAG
      ctx = new VerilatedContext;
      ctx->commandArgs(argc, argv);
      ctx->traceEverOn(true);
      dut = new VL1Core{ctx};
      tfp = new VerilatedFstC{ctx};
      dut->trace(tfp, 99);
      tfp->open(fst_file);
      assert(tfp->isOpen());
    #else
      dut = new VL1Core;
    #endif

      dut->reset = 1;
      dut->clock = 0;
      for(int k = 0; k < 5; ++k) {
        // 1 tick here
        for(int kk = 0; kk < 2; ++kk) {
          dut->eval();
        #ifdef SIMFLAG
          tfp->dump(ctx->time());     // t=0 处的唯一一次 dump
          ctx->timeInc(500);
        #endif
          dut->clock ^= 1;
        }
        ++period;
      }
    }

    void tick() {
      dut->reset = 0;
      for(int i=0;i<2;++i) {
          dut->eval();
        #ifdef SIMFLAG
          tfp->dump(ctx->time());     // t=0 处的唯一一次 dump
          ctx->timeInc(500);
        #endif
          dut->clock ^= 1;
      }
      ++period;
    }

    ~MyCPUTester() {
      std::cerr << "[~MyCPUTester] destructor called, period=" << period << "\n";
#ifdef SIMFLAG
      if(tfp != nullptr) {
        tfp->close();
        delete tfp;
        tfp = nullptr;
      }
#endif
      if(dut) {
        delete dut;
        dut = nullptr;
      }
    }

    unsigned long long get_period() const {
      return period;
    }

    void set_stop_flag(bool value) {
      stop_flag = value;
    }

    bool get_stop_flag() const {
      return stop_flag;
    }

  private:
#ifdef SIMFLAG
    VerilatedFstC *tfp;
    VerilatedContext *ctx;
#endif
    uint64_t tm;
    uint64_t period;
    bool stop_flag = false;
    VL1Core *dut;
};

static MyCPUTester *tester = nullptr;

extern "C" {
  VISABLE bool get_dut_pc(int hart_id, unsigned long long pcs[], int& commit_num) {
    if(hart_id > MAX_HART_ID) {
      return false;
    }
    for(int i=0;i<dut_commit_nums[hart_id];++i) {
      pcs[i] = dut_commit_pcs[hart_id][i];
    }
    commit_num = dut_commit_nums[hart_id];
    return true;
  }

  VISABLE bool dut_init(int argc, const char *argv[]) {
    tester = new MyCPUTester(argc, argv, "mycpu_waveform.fst");
    std::cout << "DUT init done" << std::endl;
    memset(dut_commit_pcs, 0, sizeof(unsigned long long) * (MAX_HART_ID + 1) * MAX_FETCH_WIDTH);
    memset(dut_commit_nums, 0, sizeof(size_t) * (MAX_HART_ID + 1));
    memset(dut_gprs, 0, sizeof(unsigned long long) * (MAX_HART_ID + 1) * 32);
    // set csr values to 0
    for(int i=0;i<=MAX_HART_ID;++i) {
      for(auto& csr_id: supported_csr_ids) {
        csrs[i][(int)csr_id] = 0;
        // according to spike result
        if(csr_id == CSRID::mhartid) {
          csrs[i][(int)csr_id] = i;
        }
        if(csr_id == CSRID::mstatus) {
          csrs[i][(int)csr_id] = 0xA00000000ULL;
        }
        if(csr_id == CSRID::pmpcfg0) {
          csrs[i][(int)csr_id] = 0x0000001fULL;
        }
        if(csr_id == CSRID::pmpaddr0) {
          csrs[i][(int)csr_id] = 0x3fffffffffffffULL;
        }
      }
    }
    return true;
  }

  VISABLE bool dut_init_memory(unsigned char *content, size_t size) {
    std::cout << "DUT init memory with size: " << size << std::endl;
    dut_memory.resize(size);
    for(int i = 0; i < size; ++i) {
      dut_memory[i] = content[i];
    }
    std::cout << "DUT memory initialized with size: " << dut_memory.size() << std::endl;
    return true;
  }

  VISABLE bool dut_deinit() {
    if(tester != nullptr) {
      delete tester;
      tester = nullptr;
    }
    return true;
  }

  VISABLE bool get_gprs(int hart_id, unsigned long long gprs[], int gpr_num) {
    if(hart_id > MAX_HART_ID) {
      return false;
    }
    for(int i=0;i<gpr_num;++i) {
      gprs[i] = dut_gprs[hart_id][i];
    }
    return true;
  }

  VISABLE unsigned long long get_dut_csr(int hart_id, int csr_id) {
    if(hart_id > MAX_HART_ID || csrs[hart_id].find(csr_id) == csrs[hart_id].end()) {
      return 0;
    }
    return csrs[hart_id][csr_id];
  }

  VISABLE bool read_dut_mem(unsigned long long va, uint64_t num, uint8_t *value) {
    // mapping to pa
    if(va < 0x80000000ULL || va >= 0x80000000ULL + dut_memory.size()) {
      std::cout << "[ERROR]: read dut mem at va: 0x" << std::hex << va << std::dec << 
        " is out of range, dut memory size is " << dut_memory.size() << std::endl;
      return false;
    }
    unsigned long long pa = va - 0x80000000ULL;
    std::cout << "read dut mem at va: 0x" << 
      std::hex << va << ", pa: 0x" << pa << std::dec << ", size: " << num <<
      ",dut memory size:"<< dut_memory.size() << std::endl;
    for(int i = 0; i < num; ++i) {
      value[i] = dut_memory[pa + i];
    }
    return true;
  }

  VISABLE bool dut_clock_step() {
    if(tester == nullptr) {
      return false;
    }
    tester->tick();
    return true;
  }

  VISABLE bool get_dut_commit_infos(int hart_id, size_t& commit_num, unsigned long long commit_pcs[]) {
    commit_num = dut_commit_nums[hart_id];
    memcpy(commit_pcs, dut_commit_pcs[hart_id], sizeof(unsigned long long) * MAX_FETCH_WIDTH);
    return true;
  }

  VISABLE bool get_dut_gprs(int hart_id, unsigned long long gprs[], int gpr_num) {
    assert(hart_id <= MAX_HART_ID);
    assert(gpr_num <= 32);
    memcpy(gprs, dut_gprs[hart_id], sizeof(unsigned long long) * gpr_num);
    return true;
  }

}