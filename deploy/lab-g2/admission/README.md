# Admisión HTTP native lab

Ejecutar `python deploy/lab-g2/admission/validar.py <nginx>` con un binario oficial de Nginx. El runner reserva puertos loopback efímeros, arranca un upstream simulado, aplica la plantilla y detiene sus procesos al finalizar.

La tasa sintética de 10 peticiones por minuto toma como referencia nominal el cupo de Auth en Gateway. Nginx utiliza un mecanismo distinto y la ráfaga de dos permite tres solicitudes iniciales. El límite de dos solicitudes HTTP en proceso fuerza un caso concurrente reproducible. Los dos umbrales requieren medición y ajuste antes de cualquier uso compartido. Una dirección detrás de NAT comparte cupo y concurrencia.

La plantilla limita por socket local, con una zona de 1 MiB para cada mecanismo. Nginx gestiona el estado de tasa y libera las entradas de concurrencia al terminar las solicitudes. Los 429 generados en el borde omiten Retry-After porque este laboratorio no deriva una espera fiable de ambos mecanismos. Las respuestas del upstream conservan su cabecera. HTTP/1.1 en loopback acredita semántica L7. Las conexiones TCP y el efecto sobre HTTP/2, HTTP/3 y el TLS de Caddy siguen pendientes.
