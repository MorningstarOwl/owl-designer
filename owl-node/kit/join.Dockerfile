# The image of a machine that joined with the designer's one line: the published owl-node image with its hub's own code on
# it, so node and hub run the same thing and nothing has to be compiled here.
ARG BASE=ghcr.io/morningstarowl/owl-node:main
FROM ${BASE}
RUN rm -rf /opt/owl-node/owlnode /opt/owl-node/dsp /opt/owl-node/kit
COPY owlnode /opt/owl-node/owlnode
COPY dsp /opt/owl-node/dsp
COPY entrypoint.sh /usr/local/bin/owl-node
COPY install.sh docker-compose.yml registry-container-config entrypoint.sh kit/join.sh kit/join.Dockerfile /opt/owl-node/kit/
COPY host /opt/owl-node/kit/host
COPY ptp /opt/owl-node/kit/ptp
COPY mediamtx /opt/owl-node/kit/mediamtx
COPY screen /opt/owl-node/kit/screen
