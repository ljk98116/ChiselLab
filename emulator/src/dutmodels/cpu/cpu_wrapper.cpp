#include <dutmodels/cpu/cpu_wrapper.hpp>
#include <dutmodels/cpu/cpu_state.hpp>
#include <refmodels/spike/spike_wrapper.hpp>

#include <common/state.hpp>
#include <cmdline/argparser.hpp>

#include <cassert>
#include <string>
#include <dlfcn.h>
#include <iostream>
#include <cstring>
#include <unistd.h>
#include <chrono>
#include <memory>

namespace emulator {

  static std::unique_ptr<CPUWrapper> cpu_wrapper_ = nullptr;
  static void *cpu_handle = nullptr;

  #define GETDUTSYM(name) \
    cpu_wrapper_->name = (CPUWrapper::name##_func_t)dlsym(cpu_handle, #name)

  CPUWrapper::CPUWrapper(int argc, const char *argv[]): stop_(false), exec_(false) {
    assert(argc == 2);
  }

  CPUWrapper::~CPUWrapper() {
    exec_ = false;
    stop_ = true;
    if(cpu_thread_.joinable()) {
      cpu_thread_.join();
    }
  }

  void CPUWrapper::Start() {
    exec_ = true;
    std::thread t([this]() {
      CPUThread(this);
    });
    cpu_thread_ = std::move(t);
  }

  bool dut_init(int argc, const char *argv[]) {
    if(cpu_wrapper_ == nullptr) {
      std::cout << "start dut_init" << std::endl;
      cpu_wrapper_ = std::make_unique<CPUWrapper>(argc, argv);
      std::string dut_model_path_ = std::string(argv[1]);
      cpu_handle = dlopen(dut_model_path_.c_str(), RTLD_LAZY);
      if (!cpu_handle) {
        std::cout << "dlopen error: " << dlerror() << std::endl;
        return false;
      }    
      dlerror(); 
      GETDUTSYM(dut_init);
      GETDUTSYM(dut_init_memory);
      GETDUTSYM(dut_deinit);
      GETDUTSYM(get_dut_gprs);
      GETDUTSYM(get_dut_csr);
      GETDUTSYM(read_dut_mem);
      GETDUTSYM(dut_clock_step);
      GETDUTSYM(get_dut_commit_infos);
    }
    return true;
  }

  bool dut_init_memory(unsigned char *content, size_t size) {
    if(!cpu_wrapper_) {
      std::cout << "[FATAL]: dut memory init before wrapper created" << std::endl;
      return false;
    }
    if(cpu_wrapper_->dut_init_memory) {
      return cpu_wrapper_->dut_init_memory(content, size);
    }
    return false;
  }
  
  bool dut_start() {
    if(cpu_wrapper_ == nullptr) {
      // get dut model from so
      const char *argv[] = {"emu_main", dut_model_path.c_str()};
      if(!dut_init(2, argv)) {
        return false;
      }
    }
    cpu_wrapper_->Start();
    return true;
  }

  bool dut_status() {
    if(cpu_wrapper_) {
      return cpu_wrapper_->Status();
    }
    return false;
  }
  
  bool dut_deinit() {
    if(!cpu_wrapper_) {
      return false;
    }
    if(cpu_wrapper_->dut_deinit) {
      return cpu_wrapper_->dut_deinit();
    }
    if(cpu_handle) {
      dlclose(cpu_handle);
    }
    return false;
  }

  bool get_dut_gprs(int hart_id, unsigned long long gprs[], int gpr_num) {
    if(cpu_wrapper_->get_dut_gprs) {
      return cpu_wrapper_->get_dut_gprs(hart_id, gprs, gpr_num);
    }
    return false;
  }

  unsigned long long get_dut_csr(int hart_id, int csr_id) {
    if(cpu_wrapper_->get_dut_csr) {
      return cpu_wrapper_->get_dut_csr(hart_id, csr_id);
    }
    return 0;
  } 

  bool read_dut_mem(unsigned long long va, uint64_t num, uint8_t *value) {
    if(cpu_wrapper_->read_dut_mem) {
      return cpu_wrapper_->read_dut_mem(va, num, value);
    }
    return false;
  }

  bool dut_clock_step() {
    if(cpu_wrapper_->dut_clock_step) {
      return cpu_wrapper_->dut_clock_step();
    }
    return false;
  }

  static bool IsMemInsn(uint64_t insn) {
    return false;
  }

  static bool IsCallRetInsn(uint64_t insn) {
    return false;
  }

  static void print_dut_gprs(int hart_id = 0) {
    assert(hart_id <= MAX_HART_ID);
    for(int i=0;i<32;++i) {
      printf("GPR [%s]: 0x%016llx ", regnames[i], dut_gprs[hart_id][i]);
      if(i % 4 == 3) {
        printf("\n");
      }
    }
  }

  static void print_ref_gprs(int hart_id = 0) {
    assert(hart_id <= MAX_HART_ID);
    for(int i=0;i<32;++i) {
      printf("GPR [%s]: 0x%016llx ", regnames[i], spike_gprs_[hart_id][i]);
      if(i % 4 == 3) {
        printf("\n");
      }
    }
  }

  void CPUWrapper::CPUThread(void *ptr) {
    CPUWrapper *self = reinterpret_cast<CPUWrapper*>(ptr);
    if(!self) {
      std::cout << "[ERROR]: CPUWrapper::CPUThread get nullptr self" << std::endl;
      return;
    }
    // initialize dut cpu mem state
    if(!self->dut_init_memory(dut_memory.data(), dut_memory.size())) {
      std::cout << "[FATAL]: init dut memory failed, size is " << dut_memory.size() << std::endl;
      return;
    }

    const char *argv[] = {"emu_main"};
    if(!self->dut_init) {
      std::cout << "[FATAL]: dut init function not exist" << std::endl;
    }
    self->dut_init(1, argv);
    int steps_after_last_commit = 0;

    bool halt = false;
    int step = 0;
    int inst_cnt = 0;
    int step_running = 0;
    bool pass = false;
    while(!self->stop_ && !halt && !pass) {
      // current emu only supports 1 core
      if(self->get_dut_commit_infos) {
        self->get_dut_commit_infos(0, commit_nums[0], commit_pcs[0]);
      }
      else {
        std::cout << "[FATAL]: can not get dut commit infos" << std::endl;
      }

      if(commit_nums[0] > 0) {
        steps_after_last_commit = 0;
        inst_cnt += commit_nums[0];
        step_running = step;
      }

      // update commit states
      for(auto& csr_id_: supported_csr_ids) {
        if(self->get_dut_csr == nullptr) {
          continue;
        }
        int csr_id = (int)csr_id_;
        auto csr = self->get_dut_csr(0, csr_id);
        csrs[0][csr_id] = csr;
      }

      if(self->get_dut_gprs) {
        self->get_dut_gprs(0, dut_gprs[0], 32);
      }

      InstInfo infos[MAX_FETCH_WIDTH];
      memset(infos, 0, sizeof(InstInfo) * MAX_FETCH_WIDTH);
      // record traces
      // for(int i = 0; i < commit_nums[0]; ++i) {
      //   uint64_t insn = 0;
      //   if(self->read_dut_mem) {
      //     self->read_dut_mem(commit_pcs[0][i], 4, (uint8_t*)&insn);
      //   }
      //   infos[i].pc = commit_pcs[0][i];
      //   infos[i].inst = insn;
      //   infos[i].disasm_string = spike_disasm(insn);

      //   if(itrace.size() == ITRACE_MAX_SIZE) {
      //     itrace.pop_front();
      //   }
      //   itrace.push_back(infos[i]);
      //   // to do, mtrace and ftrace
      // }

      // call ref model while in difftest mode
      // check error then fall into halt
      if(emu_mode_ == Mode::DIFF_TEST && commit_nums[0] > 0) {
        bool fail = false;
        // check pc equal
        for(int i = 0; i < commit_nums[0] && !fail; ++i) {
          auto ref_pc = get_spike_pc(0);
          if(ref_pc != commit_pcs[0][i]) {
            printf("[ERROR]: difftest fail because pcs are different\n");
            printf("REF PC:0x%llx\n", ref_pc);
            printf("DUT PC:0x%llx\n", commit_pcs[0][i]);
            fail = true;
            break;
          }
          spike_step(0, 1);
        }
        // check gpr equal
        get_spike_gprs(0, spike_gprs_[0], 32);
        if(memcmp(spike_gprs_[0], dut_gprs[0], sizeof(uint64_t) * 32) != 0) {
          printf("[ERROR]: difftest fail because gprs are different\n");
          printf("REF SPIKE GPRS:\n");
          print_ref_gprs();
          printf("DUT GPRS:\n");
          print_dut_gprs();
          fail = true;          
        }

        auto ref_pc = get_spike_pc(0);
        if(ref_pc == 0x8000003CULL) {
          pass = true;
          break;
        }

        if(fail) {
          halt = true;
        }
        else {
          std::cout << "[INFO]: difftest pass at " << step << 
           ", with first commit pc: 0x" << std::hex << commit_pcs[0][0] << std::dec << std::endl;
        }
      }

      // dut continue exec
      if(!self->dut_clock_step()) {
        std::cout << "unexpected error when tick" << std::endl;
        halt = true;
        break;
      }
      ++steps_after_last_commit;

      // clear commit states
      commit_nums[0] = 0;
      memset(commit_pcs[0], 0, MAX_FETCH_WIDTH * sizeof(uint64_t));

      // commit timeout, exit from current program
      if(steps_after_last_commit > 1000) {
        halt = true;
        std::cout << "[ERROR]: commit timeout for 1000 clock steps" << std::endl;
      }      
      ++step;
    }

    // print last commited pcs and insts
    // print regs
    // print stats
    // print memtrace, itrace, ftrace
    self->exec_ = false;
    self->dut_deinit();
    if(halt) {
      std::cout << "[ERROR]: something wrong happened, halt current program..." << std::endl;
      if(step_running > 0) {
        std::cout << "[INFO]: current ipc is " << (float)inst_cnt / step_running << ", with total inst count: " << inst_cnt << std::endl;
      }
      std::cout << "[INFO]: dut deinit done" << std::endl;
      return;
    }
    
    if(pass) {
      std::cout << "[INFO]: DUT Model running finished, difftest pass" << std::endl;
      if(step_running > 0) {
        std::cout << "[INFO]: current ipc is " << (float)inst_cnt / step_running << ", with total inst count: " << inst_cnt << std::endl;
      }
    }
    
  }
}
