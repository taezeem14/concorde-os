#include "concorde_binder.hpp"
#include "concorde_hwc.hpp"

#include <cassert>
#include <chrono>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <sys/stat.h>
#include <sys/wait.h>
#include <thread>
#include <unistd.h>
#include <vector>

using namespace concorde::binder;

int main(int argc, char* argv[]) {
    if (argc < 2) {
        std::fprintf(stderr, "Usage: runtime_smoke_test <concorde_binder_bin>\n");
        return 1;
    }
    const std::string binderBin = argv[1];
    const std::string sockPath = "/tmp/concorde_binder_smoke_" + std::to_string(::getpid()) + ".sock";
    ::unlink(sockPath.c_str());

    const pid_t brokerPid = ::fork();
    assert(brokerPid >= 0);
    if (brokerPid == 0) {
        ::execl(binderBin.c_str(), "libconcorde_binder.so", "--daemon", sockPath.c_str(), nullptr);
        ::_exit(127);
    }

    int srvFd = -1;
    for (int i = 0; i < 40; ++i) {
        srvFd = connectBinderSocket(sockPath, 500);
        if (srvFd >= 0) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(25));
    }
    assert(srvFd >= 0);

    // 1. Ping
    assert(sendBinderFrameBlocking(srvFd, BinderOp::Ping, 1u, {}));
    BinderMessage resp{};
    assert(recvBinderFrameBlocking(srvFd, resp) && resp.op == BinderOp::Response && resp.seq == 1u);
    size_t off = 0u;
    uint32_t st = 99u;
    std::string pong;
    assert(readU32(resp.body.data(), resp.body.size(), off, st) && st == kBinderStatusOk);
    assert(readString(resp.body.data(), resp.body.size(), off, pong) && pong == "pong");

    // 2. Register service
    std::vector<uint8_t> addBody;
    appendString(addBody, "concorde.test");
    appendString(addBody, "com.concorde.os.ITest");
    assert(sendBinderFrameBlocking(srvFd, BinderOp::AddService, 2u, addBody));
    assert(recvBinderFrameBlocking(srvFd, resp) && resp.op == BinderOp::Response && resp.seq == 2u);
    off = 0u;
    uint32_t handle = 0u;
    assert(readU32(resp.body.data(), resp.body.size(), off, st) && st == kBinderStatusOk);
    assert(readU32(resp.body.data(), resp.body.size(), off, handle) && handle > 0u);

    // 3. Second client looks up service, lists services, and executes a real TRANSACT <-> REPLY
    const int cliFd = connectBinderSocket(sockPath, 500);
    assert(cliFd >= 0);
    std::vector<uint8_t> getBody;
    appendString(getBody, "concorde.test");
    assert(sendBinderFrameBlocking(cliFd, BinderOp::GetService, 10u, getBody));
    assert(recvBinderFrameBlocking(cliFd, resp) && resp.op == BinderOp::Response && resp.seq == 10u);
    off = 0u;
    uint32_t resolvedHandle = 0u;
    assert(readU32(resp.body.data(), resp.body.size(), off, st) && st == kBinderStatusOk);
    assert(readU32(resp.body.data(), resp.body.size(), off, resolvedHandle) && resolvedHandle == handle);

    assert(sendBinderFrameBlocking(cliFd, BinderOp::ListServices, 11u, {}));
    assert(recvBinderFrameBlocking(cliFd, resp) && resp.op == BinderOp::Response && resp.seq == 11u);
    off = 0u;
    uint32_t svcCount = 0u;
    assert(readU32(resp.body.data(), resp.body.size(), off, st) && st == kBinderStatusOk);
    assert(readU32(resp.body.data(), resp.body.size(), off, svcCount) && svcCount == 1u);

    // Spawn a tiny responder on srvFd
    std::thread serverThread([srvFd, handle]() {
        BinderMessage req{};
        assert(recvBinderFrameBlocking(srvFd, req) && req.op == BinderOp::Transact);
        size_t roff = 0u;
        uint32_t h = 0u, code = 0u, flags = 0u, pid = 0u, uid = 0u;
        std::vector<uint8_t> parcel;
        assert(readU32(req.body.data(), req.body.size(), roff, h) && h == handle);
        assert(readU32(req.body.data(), req.body.size(), roff, code) && code == 42u);
        assert(readU32(req.body.data(), req.body.size(), roff, flags) && flags == 0u);
        assert(readU32(req.body.data(), req.body.size(), roff, pid));
        assert(readU32(req.body.data(), req.body.size(), roff, uid));
        assert(readBlob(req.body.data(), req.body.size(), roff, parcel));
        assert(std::string(parcel.begin(), parcel.end()) == "hello-binder");

        std::vector<uint8_t> rbody;
        appendU32(rbody, kBinderStatusOk);
        appendString(rbody, "ack-42");
        assert(sendBinderFrameBlocking(srvFd, BinderOp::TransactReply, req.seq, rbody));
    });

    std::vector<uint8_t> txBody;
    appendU32(txBody, resolvedHandle);
    appendU32(txBody, 42u);
    appendU32(txBody, 0u);
    appendString(txBody, "hello-binder");
    assert(sendBinderFrameBlocking(cliFd, BinderOp::Transact, 12u, txBody));
    assert(recvBinderFrameBlocking(cliFd, resp) && resp.op == BinderOp::Response && resp.seq == 12u);
    off = 0u;
    std::string replyPayload;
    assert(readU32(resp.body.data(), resp.body.size(), off, st) && st == kBinderStatusOk);
    assert(readString(resp.body.data(), resp.body.size(), off, replyPayload) && replyPayload == "ack-42");
    serverThread.join();

    // 4. GetStats
    assert(sendBinderFrameBlocking(cliFd, BinderOp::GetStats, 13u, {}));
    assert(recvBinderFrameBlocking(cliFd, resp) && resp.op == BinderOp::Response && resp.seq == 13u);
    off = 0u;
    std::string statsJson;
    assert(readU32(resp.body.data(), resp.body.size(), off, st) && st == kBinderStatusOk);
    assert(readString(resp.body.data(), resp.body.size(), off, statsJson));
    assert(statsJson.find("\"transactions\":1") != std::string::npos);

    // 5. DeathNotify when service owner disconnects
    ::close(srvFd);
    BinderMessage deathMsg{};
    assert(recvBinderFrameBlocking(cliFd, deathMsg) && deathMsg.op == BinderOp::DeathNotify);
    ::close(cliFd);

    // Clean shutdown
    ::kill(brokerPid, SIGTERM);
    int wstatus = 0;
    ::waitpid(brokerPid, &wstatus, 0);
    ::unlink(sockPath.c_str());

    std::puts("PASS: concorde-binderd smoke test (ping, add/get/list, transact/reply, stats, death_notify)");
    return 0;
}
