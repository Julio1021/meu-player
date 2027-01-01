import subprocess,json,wave,array,os
F=["Bom dia, pessoal. Hoje vamos estudar os princípios da licitação.","O primeiro deles é o princípio da legalidade.","Anotem isso no caderno, porque cai em prova.","A administração só pode fazer o que a lei autoriza.","Já o particular pode fazer tudo o que a lei não proíbe.","Vamos resolver uma questão sobre esse assunto.","A resposta correta é a letra c.","Agora vejam o princípio da impessoalidade."]
P=[2.0,0.8,3.0,1.2,5.0,0.3,2.5,12.0]; T=24000; som=array.array('h'); pausas=[]
partes=[]
for i,t in enumerate(F):
    subprocess.run(['espeak-ng','-v','pt-br','-s','150','-w',f'/tmp/{i}.wav',t],check=True)
    subprocess.run(['ffmpeg','-loglevel','error','-y','-i',f'/tmp/{i}.wav','-af','silenceremove=start_periods=1:start_threshold=-45dB,areverse,silenceremove=start_periods=1:start_threshold=-45dB,areverse','-ar',str(T),'-ac','1',f'/tmp/{i}b.wav'],check=True)
    w=wave.open(f'/tmp/{i}b.wav'); partes.append(array.array('h',w.readframes(w.getnframes())))
for rep in range(5):
    for x,p in zip(partes,P):
        som.extend(x); a=len(som)/T; som.extend(array.array('h',[0])*int(p*T)); pausas.append([a,len(som)/T])
w=wave.open('/tmp/aula.wav','w'); w.setnchannels(1); w.setsampwidth(2); w.setframerate(T); w.writeframes(som.tobytes()); w.close()
d=len(som)/T; os.makedirs('prints',exist_ok=True); json.dump({'dur':d,'pausas':pausas},open('prints/pausas.json','w'))
subprocess.run(['ffmpeg','-loglevel','error','-y','-f','lavfi','-i',f'testsrc=size=1280x720:rate=30:duration={d}','-i','/tmp/aula.wav','-af','aresample=48000,anoisesrc=a=0.0001:r=48000[n];[0:a][n]amix' if False else 'aresample=48000','-c:v','libx264','-preset','veryfast','-g','150','-pix_fmt','yuv420p','-c:a','aac','-b:a','96k','-ac','2','-movflags','+faststart','-shortest','/tmp/aula_720p_x.mp4'],check=True)
os.makedirs('/tmp/hls',exist_ok=True)
subprocess.run('ffmpeg -loglevel error -y -i /tmp/aula_720p_x.mp4 -c copy -hls_time 6 -hls_playlist_type vod /tmp/hls/a.m3u8',shell=True,check=True)
subprocess.run('ffmpeg -loglevel error -y -i /tmp/aula_720p_x.mp4 -t 12 -vf scale=640:360 -ac 1 -ar 44100 -c:v libx264 -preset veryfast -c:a aac /tmp/curto.mp4',shell=True,check=True)
