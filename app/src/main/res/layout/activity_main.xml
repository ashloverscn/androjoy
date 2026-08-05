import socket
import threading
import pyvjoy

# Configuration Constants
TCP_PORT = 5000

# Windows Bluetooth RFCOMM Constants
AF_BTH = 32
BTPROTO_RFCOMM = 3

# Shared vJoy instance and threading lock for safety
vjoy_device = None
vjoy_lock = threading.Lock()


def get_local_ip():
  """Helper to find the active local private network IP."""
  s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
  try:
    s.connect(("10.255.255.255", 1))
    local_ip = s.getsockname()[0]
  except Exception:
    local_ip = "127.0.0.1"
  finally:
    s.close()
  return local_ip


def process_packet(data_str, client_type):
  """Parses incoming AETR string lines and updates vJoy."""
  global vjoy_device
  lines = data_str.strip().split("\n")
  for line in lines:
    parts = line.strip().split(",")
    if len(parts) == 4:
      try:
        aileron = int(parts[0])
        elevator = int(parts[1])
        throttle = int(parts[2])
        rudder = int(parts[3])

        print(
            f"[{client_type}] Aileron: {aileron:5d} | Elevator: {elevator:5d} |"
            f" Throttle: {throttle:5d} | Rudder: {rudder:5d}",
            end="\r",
        )

        with vjoy_lock:
          vjoy_device.set_axis(pyvjoy.HID_USAGE_X, aileron)
          vjoy_device.set_axis(pyvjoy.HID_USAGE_Y, elevator)
          vjoy_device.set_axis(pyvjoy.HID_USAGE_Z, throttle)
          vjoy_device.set_axis(pyvjoy.HID_USAGE_RZ, rudder)
      except ValueError:
        continue


def handle_client(conn, addr, client_type):
  """Handles data streams from any connected client (TCP or Bluetooth)."""
  print(f"\n[+] Connected successfully to [{client_type}] client: {addr}")
  buffer = ""

  try:
    while True:
      data = conn.recv(1024)
      if not data:
        print(f"\n[-] [{client_type}] Connection closed by remote client: {addr}")
        break

      buffer += data.decode("utf-8", errors="ignore")
      if "\n" in buffer:
        process_packet(buffer, client_type)
        buffer = ""  # Clear buffer after processing
  except Exception as e:
    print(f"\n[-] [{client_type}] Error with client {addr}: {e}")
  finally:
    try:
      conn.close()
    except:
      pass
    print(f"\n[*] [{client_type}] Client {addr} disconnected. Listening...")


def tcp_server_thread():
  """Runs the Wi-Fi TCP server loop in a background thread."""
  server_socket = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
  server_socket.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)

  try:
    server_socket.bind(("0.0.0.0", TCP_PORT))
    server_socket.listen(5)
    while True:
      conn, addr = server_socket.accept()
      threading.Thread(
          target=handle_client, args=(conn, addr, "TCP"), daemon=True
      ).start()
  except Exception as e:
    print(f"[-] TCP Server error: {e}")
  finally:
    server_socket.close()


def bluetooth_server_thread():
  """Runs the Bluetooth RFCOMM server loop using the Windows AF_BTH protocol."""
  server_sock = socket.socket(AF_BTH, socket.SOCK_STREAM, BTPROTO_RFCOMM)
  bt_port = 1

  try:
    server_sock.bind(("00:00:00:00:00:00", bt_port))
  except OSError:
    try:
      # Fallback to dynamic port allocation if port 1 is occupied/restricted
      server_sock.bind(("00:00:00:00:00:00", 0))
      bt_port = server_sock.getsockname()[1]
    except Exception as ex:
      print(f"[-] Bluetooth critical bind error: {ex}")
      return

  server_sock.listen(5)
  print(
      f"[*] Bluetooth RFCOMM Server active & listening on channel {bt_port}..."
  )

  try:
    while True:
      client_sock, client_info = server_sock.accept()
      threading.Thread(
          target=handle_client, args=(client_sock, client_info, "BT"), daemon=True
      ).start()
  except Exception as e:
    print(f"[-] Bluetooth Server error: {e}")
  finally:
    server_sock.close()


def start_receiver():
  global vjoy_device
  try:
    vjoy_device = pyvjoy.VJoyDevice(1)
    print("vJoy Device 1 connected successfully.")
  except Exception as e:
    print(f"Failed to connect to vJoy. Is it installed? Error: {e}")
    exit(1)

  host_ip = get_local_ip()

  print("=" * 60)
  print(f"[*] Simultaneous Dual Receiver Active (TCP & Bluetooth)")
  print(f"[*] Local IP Address   : {host_ip}")
  print(f"[*] TCP Port           : {TCP_PORT}")
  print("=" * 60)

  # Start TCP and Bluetooth listeners on independent threads
  threading.Thread(target=tcp_server_thread, daemon=True).start()
  threading.Thread(target=bluetooth_server_thread, daemon=True).start()

  try:
    while True:
      threading.Event().wait(1)
  except KeyboardInterrupt:
    print("\n[!] Dual Receiver stopped manually by user.")


if __name__ == "__main__":
  start_receiver()
