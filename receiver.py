import socket
import pyvjoy

# Network Configuration
PORT = 5000  # Match this with your Android app port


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


def start_receiver():
  # Initialize vJoy Device 1
  try:
    j = pyvjoy.VJoyDevice(1)
    print("vJoy Device 1 connected successfully.")
  except Exception as e:
    print(f"Failed to connect to vJoy. Is it installed? Error: {e}")
    exit(1)

  host_ip = get_local_ip()

  server_socket = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
  server_socket.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)

  try:
    server_socket.bind(("0.0.0.0", PORT))
    server_socket.listen(1)

    print("=" * 45)
    print(f"[*] Receiver Active & Listening")
    print(f"[*] Local IP Address : {host_ip}")
    print(f"[*] Port             : {PORT}")
    print(f"[*] Full Connection  : {host_ip}:{PORT}")
    print("=" * 45)

    while True:
      print("\n[*] Waiting for Android controller connection...")
      conn, addr = server_socket.accept()
      print(f"[+] Connected successfully to Android device: {addr}")

      try:
        while True:
          data = conn.recv(1024).decode("utf-8")
          if not data:
            print("[-] Connection closed by remote client.")
            break

          # Expected incoming format: "AILERON,ELEVATOR,THROTTLE,RUDDER"
          # Each value ranges from 0 to 32767
          lines = data.strip().split("\n")
          for line in lines:
            parts = line.strip().split(",")
            if len(parts) == 4:
              try:
                aileron = int(parts[0])
                elevator = int(parts[1])
                throttle = int(parts[2])
                rudder = int(parts[3])

                # Print live AETR values to the terminal
                print(
                    f"Aileron: {aileron:5d} | Elevator: {elevator:5d} |"
                    f" Throttle: {throttle:5d} | Rudder: {rudder:5d}",
                    end="\r",
                )

                # Update vJoy axes
                j.set_axis(
                    pyvjoy.HID_USAGE_X, aileron
                )  # Right stick X -> Aileron
                j.set_axis(
                    pyvjoy.HID_USAGE_Y, elevator
                )  # Right stick Y -> Elevator
                j.set_axis(
                    pyvjoy.HID_USAGE_Z, throttle
                )  # Left stick Y -> Throttle
                j.set_axis(
                    pyvjoy.HID_USAGE_RZ, rudder
                )  # Left stick X -> Rudder (Rotation Z)

              except ValueError:
                continue

      except socket.error as e:
        print(f"\n[-] Socket error occurred: {e}")
      finally:
        conn.close()
        print("\n[*] Client socket closed. Ready for auto-reconnect...")

  except KeyboardInterrupt:
    print("\n[!] Receiver stopped manually by user.")
  finally:
    server_socket.close()
    print("Server closed.")


if __name__ == "__main__":
  start_receiver()