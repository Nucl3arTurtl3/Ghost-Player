// Copyright (C) 2027 Ghost Cable TV contributors
// SPDX-License-Identifier: GPL-3.0-only

// Ghost Cable TV's OpenVPN client: OpenVPN's own core (openvpn3) as a small program of its own. It makes the encrypted connection and nothing
// else. The engine (wireguard/ovpn.go) starts it and hands it one end of a socket pair as file 3: every packet for and from the tunnel goes
// over that, one message each, so no Android VPN permission is needed and no other app's traffic is touched. An executable named
// libghost_ovpn.so, so Android extracts it with the app's native libraries.
//
// On stdin: a line "<profile bytes> <user name bytes> <password bytes>", then those three. It ends when stdin closes.
// On stdout, a line each: "UP <mtu> <all traffic: 0|1> ip=<address> ... dns=<address> ...", "DOWN", and "FAIL <event>" when it gave up.
// On stderr: event names only, as logs may be sent to the developers: no addresses, no names.

#include <unistd.h>
#include <fcntl.h>
#include <csignal>
#include <cstdio>
#include <iostream>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include <openvpn/common/platform.hpp>

// The core's own log holds addresses and names. It goes to Client::log(), which drops it.
#define OPENVPN_CORE_API_VISIBILITY_HIDDEN
#include <client/ovpncli.cpp>

using namespace openvpn;

namespace {

constexpr int TUNNEL_FD = 3;

void say(const std::string &line)
{
    static std::mutex m;
    const std::lock_guard<std::mutex> lock(m);
    const std::string s = line + "\n";
    (void)!write(STDOUT_FILENO, s.data(), s.size());
}

class Client : public ClientAPI::OpenVPNClient
{
  public:
    // The tunnel as the server describes it, gathered and then told in one line.
    bool tun_builder_new() override
    {
        addresses.clear();
        dns.clear();
        mtu = 1500;
        everything = false;
        return true;
    }
    bool tun_builder_set_layer(int layer) override { return layer == 3; }
    bool tun_builder_set_remote_address(const std::string &, bool) override { return true; }
    bool tun_builder_add_address(const std::string &address, int, const std::string &, bool, bool) override
    {
        addresses.push_back(address);
        return true;
    }
    bool tun_builder_set_route_metric_default(int) override { return true; }
    bool tun_builder_reroute_gw(bool ipv4, bool, unsigned int) override
    {
        everything = everything || ipv4;
        return true;
    }
    // Whatever the routes say, all of a playlist's traffic goes into the tunnel: what its server doesn't pass on fails, and never goes around it.
    bool tun_builder_add_route(const std::string &, int prefix, int, bool ipv6) override
    {
        everything = everything || (!ipv6 && prefix <= 1);
        return true;
    }
    bool tun_builder_exclude_route(const std::string &, int, int, bool) override { return true; }
    bool tun_builder_set_dns_options(const DnsOptions &options) override
    {
        for (const auto &server : options.servers)
            for (const auto &a : server.second.addresses)
                dns.push_back(a.address);
        return true;
    }
    bool tun_builder_set_mtu(int m) override
    {
        mtu = m;
        return true;
    }
    bool tun_builder_set_session_name(const std::string &) override { return true; }
    bool tun_builder_add_proxy_bypass(const std::string &) override { return true; }
    bool tun_builder_set_proxy_auto_config_url(const std::string &) override { return true; }
    bool tun_builder_set_proxy_http(const std::string &, int) override { return true; }
    bool tun_builder_set_proxy_https(const std::string &, int) override { return true; }
    bool tun_builder_add_wins_server(const std::string &) override { return true; }
    bool tun_builder_set_allow_family(int, bool) override { return true; }
    bool tun_builder_set_allow_local_dns(bool) override { return true; }
    int tun_builder_establish() override { return fcntl(TUNNEL_FD, F_DUPFD_CLOEXEC, 10); } // the core closes its own at every reconnect
    bool tun_builder_persist() override { return true; }
    void tun_builder_teardown(bool) override { }
    bool socket_protect(openvpn_io::detail::socket_type, std::string, bool) override { return true; }

    bool pause_on_connection_timeout() override { return false; }
    void event(const ClientAPI::Event &e) override
    {
        std::cerr << "ovpn: " + e.name + "\n" << std::flush;
        started = started || e.name == "RESOLVE" || e.name == "WAIT";
        if (e.name == "CONNECTED")
        {
            std::string line = "UP " + std::to_string(mtu) + (everything ? " 1" : " 0");
            for (const auto &a : addresses)
                line += " ip=" + a;
            for (const auto &d : dns)
                line += " dns=" + d;
            say(line);
        }
        else if (e.name == "RECONNECTING" || e.name == "DISCONNECTED")
            say("DOWN");
        if (e.fatal || e.name == "DYNAMIC_CHALLENGE")
        {
            failed = true;
            say("FAIL " + e.name);
        }
    }
    void acc_event(const ClientAPI::AppCustomControlMessageEvent &) override { }
    void log(const ClientAPI::LogInfo &) override { }
    void external_pki_cert_request(ClientAPI::ExternalPKICertRequest &r) override { r.error = true; }
    void external_pki_sign_request(ClientAPI::ExternalPKISignRequest &r) override { r.error = true; }

    bool failed = false, started = false;

  private:
    std::vector<std::string> addresses, dns;
    int mtu = 1500;
    bool everything = false;
};

bool take(size_t n, std::string &into)
{
    if (n > 1024 * 1024)
        return false;
    into.resize(n);
    size_t got = 0;
    while (got < n)
    {
        const ssize_t k = read(STDIN_FILENO, into.data() + got, n - got);
        if (k <= 0)
            return false;
        got += size_t(k);
    }
    return true;
}

} // namespace

int main()
{
    std::signal(SIGPIPE, SIG_IGN);
    std::string head, c;
    while (head.size() < 100 && take(1, c) && c != "\n")
        head += c;
    size_t a = 0, b = 0, d = 0;
    ClientAPI::Config config;
    ClientAPI::ProvideCreds login;
    if (std::sscanf(head.c_str(), "%zu %zu %zu", &a, &b, &d) != 3 || !take(a, config.content) || !take(b, login.username) || !take(d, login.password))
    {
        say("FAIL INPUT");
        return 1;
    }
    config.guiVersion = "ghost-cable-tv"; // what the server may see; nothing about the person or the device
    config.compressionMode = "asym";      // what an old server sends compressed is read; nothing is sent so
    config.tunPersist = true;
    config.enableNonPreferredDCAlgorithms = true; // AES-CBC, which many providers still use
    config.tlsCertProfileOverride = "legacy-default";

    Client client;
    const ClientAPI::EvalConfig eval = client.eval_config(config);
    if (eval.error)
    {
        // The reason names options of the file, never their values. Only its first line, and only words.
        std::string why;
        for (const char ch : eval.message.substr(0, eval.message.find('\n')))
            why += std::isalnum(static_cast<unsigned char>(ch)) || ch == '-' ? ch : ' ';
        std::cerr << "ovpn: profile: " << why.substr(0, 200) << std::endl;
        say("FAIL PROFILE");
        return 1;
    }
    if (const ClientAPI::Status s = client.provide_creds(login); s.error)
    {
        say("FAIL LOGIN");
        return 1;
    }
    std::thread([&client]
                {
        char buf[64];
        while (read(STDIN_FILENO, buf, sizeof buf) > 0) { }
        client.stop();
        sleep(3); // it says goodbye to the server; not for longer than this
        _exit(0); })
        .detach();
    const ClientAPI::Status s = client.connect(); // until stop() or a fatal event
    if (s.error && !client.failed)
        say(client.started ? "FAIL CONNECT" : "FAIL PROFILE"); // before the first packet: an option of the file it can't do
    _exit(s.error ? 1 : 0);
}
