#include <iostream>
#include <string>
#include <sstream>
#include <thread>
#include <mutex>
#include <chrono>

#ifdef _WIN32
    #include <winsock2.h>
    #include <ws2bth.h>
    #pragma comment(lib, "ws2_32.lib")
    
    // vJoy headers (Windows only)
    #include "public.h"
    #include "vjoyinterface.h"
    
    typedef SOCKET socket_t;
#else
    #include <sys/socket.h>
    #include <netinet/in.h>
    #include <arpa/inet.h>
    #include <unistd.h>
    #include <netdb.h>
    #include <bluetooth/bluetooth.h>
    #include <bluetooth/rfcomm.h>
    
    typedef int socket_t;
    const socket_t INVALID_SOCKET = -1;
    const int SOCKET_ERROR = -1;
    inline void closesocket(socket_t s) { close(s); }
#endif

// Configuration Constants
const int TCP_PORT = 5000;

// Mutex for thread safety
std::mutex vjoy_mutex;

// Helper to get local IP address
std::string get_local_ip() {
    char hostname[256];
    if (gethostname(hostname, sizeof(hostname)) == SOCKET_ERROR) {
        return "127.0.0.1";
    }
    struct hostent* host_entry = gethostbyname(hostname);
    if (host_entry == nullptr || host_entry->h_addr_list[0] == nullptr) {
        return "127.0.0.1";
    }
    struct in_addr addr;
    memcpy(&addr, host_entry->h_addr_list[0], sizeof(struct in_addr));
    return std::string(inet_ntoa(addr));
}

// Parses incoming AETR packet string and updates vJoy (or simulates on non-Windows)
void process_packet(const std::string& data_str, const std::string& client_type) {
    std::stringstream ss(data_str);
    std::string line;

    while (std::getline(ss, line)) {
        if (!line.empty() && line.back() == '\r') {
            line.pop_back();
        }

        std::stringstream line_ss(line);
        std::string part;
        std::string parts[4];
        int count = 0;

        while (std::getline(line_ss, part, ',') && count < 4) {
            parts[count++] = part;
        }

        if (count == 4) {
            try {
                int aileron = std::stoi(parts[0]);
                int elevator = std::stoi(parts[1]);
                int throttle = std::stoi(parts[2]);
                int rudder = std::stoi(parts[3]);

                std::cout << "[" << client_type << "] Aileron: " << aileron 
                          << " | Elevator: " << elevator 
                          << " | Throttle: " << throttle 
                          << " | Rudder: " << rudder << "\r" << std::flush;

                std::lock_guard<std::mutex> lock(vjoy_mutex);
#ifdef _WIN32
                SetAxis(aileron, 1, HID_USAGE_X);
                SetAxis(elevator, 1, HID_USAGE_Y);
                SetAxis(throttle, 1, HID_USAGE_Z);
                SetAxis(rudder, 1, HID_USAGE_RZ);
#else
                // Stub for Linux / non-Windows execution platforms
#endif
            }
            catch (const std::exception&) {
                continue;
            }
        }
    }
}

// Handles connected client socket streams
void handle_client(socket_t client_socket, std::string client_type) {
    std::cout << "\n[+] Connected successfully to [" << client_type << "] client.\n";
    char buffer[1024];
    std::string data_stream = "";

    while (true) {
        int bytes_received = recv(client_socket, buffer, sizeof(buffer) - 1, 0);
        if (bytes_received <= 0) {
            std::cout << "\n[-] [" << client_type << "] Connection closed by remote client.\n";
            break;
        }

        buffer[bytes_received] = '\0';
        data_stream.append(buffer);

        size_t newline_pos;
        while ((newline_pos = data_stream.find('\n')) != std::string::npos) {
            std::string packet = data_stream.substr(0, newline_pos + 1);
            data_stream.erase(0, newline_pos + 1);
            process_packet(packet, client_type);
        }
    }

    closesocket(client_socket);
    std::cout << "\n[*] [" << client_type << "] Client disconnected. Listening...\n";
}

// TCP Server Thread Loop
void tcp_server_thread() {
    socket_t server_socket = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (server_socket == INVALID_SOCKET) {
        std::cerr << "[-] TCP Socket creation failed.\n";
        return;
    }

    int opt = 1;
    setsockopt(server_socket, SOL_SOCKET, SO_REUSEADDR, (char*)&opt, sizeof(opt));

    sockaddr_in server_addr{};
    server_addr.sin_family = AF_INET;
    server_addr.sin_addr.s_addr = INADDR_ANY;
    server_addr.sin_port = htons(TCP_PORT);

    if (bind(server_socket, (sockaddr*)&server_addr, sizeof(server_addr)) == SOCKET_ERROR) {
        std::cerr << "[-] TCP Bind failed on port " << TCP_PORT << ".\n";
        closesocket(server_socket);
        return;
    }

    if (listen(server_socket, 5) == SOCKET_ERROR) {
        std::cerr << "[-] TCP Listen failed.\n";
        closesocket(server_socket);
        return;
    }

    std::cout << "[*] TCP Server listening on port " << TCP_PORT << "...\n";

    while (true) {
        socket_t client_socket = accept(server_socket, nullptr, nullptr);
        if (client_socket == INVALID_SOCKET) continue;

        std::thread(handle_client, client_socket, "TCP").detach();
    }

    closesocket(server_socket);
}

// Bluetooth RFCOMM Server Thread Loop
void bluetooth_server_thread() {
#ifdef _WIN32
    socket_t server_sock = socket(AF_BTH, SOCK_STREAM, BTHPROTO_RFCOMM);
    if (server_sock == INVALID_SOCKET) {
        std::cerr << "[-] Bluetooth AF_BTH Socket creation failed. Make sure Bluetooth is enabled.\n";
        return;
    }

    SOCKADDR_BTH sa{};
    sa.addressFamily = AF_BTH;
    sa.btAddr = 0;
    sa.port = BT_PORT_ANY;

    if (bind(server_sock, (sockaddr*)&sa, sizeof(sa)) == SOCKET_ERROR) {
        std::cerr << "[-] Bluetooth Bind failed.\n";
        closesocket(server_sock);
        return;
    }

    int namelen = sizeof(sa);
    getsockname(server_sock, (sockaddr*)&sa, &namelen);
    int bt_port = sa.port;

    if (listen(server_sock, 5) == SOCKET_ERROR) {
        std::cerr << "[-] Bluetooth Listen failed.\n";
        closesocket(server_sock);
        return;
    }

    std::cout << "[*] Windows Bluetooth RFCOMM Server active on channel " << bt_port << "...\n";

    while (true) {
        SOCKADDR_BTH client_sa{};
        int client_sa_len = sizeof(client_sa);
        socket_t client_sock = accept(server_sock, (SOCKADDR*)&client_sa, &client_sa_len);
        if (client_sock == INVALID_SOCKET) continue;

        std::thread(handle_client, client_sock, "BT").detach();
    }
    closesocket(server_sock);
#else
    int server_sock = socket(AF_BLUETOOTH, SOCK_STREAM, BTPROTO_RFCOMM);
    if (server_sock < 0) {
        std::cerr << "[-] Linux Bluetooth socket creation failed.\n";
        return;
    }

    struct sockaddr_rc loc_addr = { 0 };
    loc_addr.rc_family = AF_BLUETOOTH;
    loc_addr.rc_bdaddr = *BDADDR_ANY;
    loc_addr.rc_channel = (uint8_t)1;

    if (bind(server_sock, (struct sockaddr*)&loc_addr, sizeof(loc_addr)) < 0) {
        std::cerr << "[-] Linux Bluetooth Bind failed.\n";
        closesocket(server_sock);
        return;
    }

    if (listen(server_sock, 5) < 0) {
        std::cerr << "[-] Linux Bluetooth Listen failed.\n";
        closesocket(server_sock);
        return;
    }

    std::cout << "[*] Linux BlueZ RFCOMM Server active on channel 1...\n";

    while (true) {
        struct sockaddr_rc rem_addr = { 0 };
        socklen_t opt = sizeof(rem_addr);
        int client_sock = accept(server_sock, (struct sockaddr*)&rem_addr, &opt);
        if (client_sock < 0) continue;

        std::thread(handle_client, client_sock, "BT").detach();
    }
    closesocket(server_sock);
#endif
}

int main() {
#ifdef _WIN32
    WSADATA wsaData;
    if (WSAStartup(MAKEWORD(2, 2), &wsaData) != 0) {
        std::cerr << "[-] WSAStartup failed.\n";
        return 1;
    }

    if (!vJoyEnabled()) {
        std::cerr << "[-] vJoy driver not enabled or installed.\n";
        std::cout << "Press Enter to exit...";
        std::cin.get();
        WSACleanup();
        return 1;
    }

    if (!AcquireVJD(1)) {
        std::cerr << "[-] Failed to acquire vJoy Device 1. Ensure it is not already claimed.\n";
        std::cout << "Press Enter to exit...";
        std::cin.get();
        WSACleanup();
        return 1;
    }
#endif

    std::string host_ip = get_local_ip();

    std::cout << "============================================================\n";
    std::cout << "[*] Cross-Platform C++ Dual Receiver Active (TCP & Bluetooth)\n";
    std::cout << "[*] Local IP Address    : " << host_ip << "\n";
    std::cout << "[*] TCP Port            : " << TCP_PORT << "\n";
    std::cout << "============================================================\n";

    std::thread(tcp_server_thread).detach();
    std::thread(bluetooth_server_thread).detach();

    // Keep main thread alive
    while (true) {
        std::this_thread::sleep_for(std::chrono::seconds(1));
    }

#ifdef _WIN32
    RelinquishVJD(1);
    WSACleanup();
#endif
    return 0;
}