// SPDX-License-Identifier: AGPL-3.0-or-later
using System.Text.Json;
using System.Text.RegularExpressions;

namespace PaulsPortal;
public sealed record Camera(string Id,string Name,string Model,string Stream,int Fps,bool Selected=true);
public sealed class Preferences
{
    public string Origin {get;set;}="";
    public int Port {get;set;}=8554;
    public int Layout {get;set;}=4;
    public int Cache {get;set;}=350;
    public int Rotation {get;set;}=10;
    public List<Camera> Cameras {get;set;}=new();
}
public static class Registry
{
    static readonly JsonSerializerOptions JsonOptions=new(){WriteIndented=true};
    static readonly string Folder=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"PaulsPortal");
    static readonly string FileName=Path.Combine(Folder,"settings.json");
    public static string Normalize(string value)
    {
        value=value.Trim();
        if(!value.Contains("://"))value="https://"+value;
        if(!Uri.TryCreate(value,UriKind.Absolute,out var u)||u.Scheme!="https"||string.IsNullOrEmpty(u.Host)||
            u.UserInfo!=""||u.Query!=""||u.Fragment!=""||u.AbsolutePath!="/")
            throw new ArgumentException("Enter the HTTPS portal address, without a path.");
        return u.GetLeftPart(UriPartial.Authority);
    }
    public static Preferences Load()
    {
        if(!File.Exists(FileName))return new();
        var p=JsonSerializer.Deserialize<Preferences>(File.ReadAllText(FileName))??throw new InvalidDataException("Invalid settings");
        if(p.Cameras==null||p.Cameras.Count>12||p.Port<1||p.Port>65535||p.Layout<1||p.Layout>12||p.Cache<150||p.Cache>2000||
           !new[]{5,10,15,30,60}.Contains(p.Rotation))throw new InvalidDataException("Invalid settings values");
        if(p.Origin!="")p.Origin=Normalize(p.Origin);
        return p;
    }
    public static void Save(Preferences p)
    {
        Directory.CreateDirectory(Folder);string tmp=FileName+".tmp";
        File.WriteAllText(tmp,JsonSerializer.Serialize(p,JsonOptions));File.Move(tmp,FileName,true);
    }
    static string Token(JsonElement e,string key)
    {
        string value=e.GetProperty(key).GetString()??"";
        if(!Regex.IsMatch(value,@"\A[A-Za-z0-9_-]{1,64}\z"))throw new InvalidDataException("Invalid camera identifier");
        return value;
    }
    static string Name(JsonElement e,string key,int max)
    {
        string value=e.GetProperty(key).GetString()??"";
        if(string.IsNullOrWhiteSpace(value)||value.Length>max||value.Any(char.IsControl))throw new InvalidDataException("Invalid camera name");
        return value.Trim();
    }
    public static List<Camera> Parse(string json)
    {
        using var doc=JsonDocument.Parse(json);
        var entries=doc.RootElement.GetProperty("cameras");if(entries.ValueKind!=JsonValueKind.Array||entries.GetArrayLength()>12)
            throw new InvalidDataException("Invalid camera registry size");
        var ids=new HashSet<string>();var streams=new HashSet<string>();var list=new List<Camera>();
        foreach(var e in entries.EnumerateArray())
        {
            string id=Token(e,"id"),stream=Token(e,"stream");
            int fps=e.GetProperty("fps").GetInt32();
            if(!ids.Add(id)||!streams.Add(stream)||fps<1||fps>120||!string.Equals(e.GetProperty("quality").GetString(),"SD",StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("Invalid or duplicate camera");
            list.Add(new Camera(id,Name(e,"name",50),Name(e,"model",80),stream,fps));
        }
        return list;
    }
    public static List<Camera> Merge(List<Camera> old,List<Camera> fresh)
    {
        var map=fresh.ToDictionary(c=>c.Id);var result=new List<Camera>();
        foreach(var c in old)if(map.Remove(c.Id,out var current))result.Add(current with {Selected=c.Selected});
        result.AddRange(fresh.Where(c=>map.ContainsKey(c.Id)));
        return result;
    }
    public static Uri Stream(Preferences p,Camera c)=>new UriBuilder("rtsp",new Uri(p.Origin).Host,p.Port,c.Stream).Uri;
    public static async Task<List<Camera>> Fetch(string origin,CancellationToken token)
    {
        using var handler=new HttpClientHandler{AllowAutoRedirect=false};
        using var http=new HttpClient(handler){Timeout=TimeSpan.FromSeconds(8),MaxResponseContentBufferSize=128*1024};
        using var response=await http.GetAsync(origin+"/api/cameras",token);
        response.EnsureSuccessStatusCode();
        return Parse(await response.Content.ReadAsStringAsync(token));
    }
    public static void SelfTest()
    {
        const string sample="{\"cameras\":[{\"id\":\"a\",\"name\":\"Front\",\"model\":\"RLC-1212A\",\"stream\":\"front\",\"quality\":\"SD\",\"fps\":10},{\"id\":\"b\",\"name\":\"Rear\",\"model\":\"RLC-510WA\",\"stream\":\"rear\",\"quality\":\"SD\",\"fps\":10}]}";
        var list=Parse(sample);
        var old=new List<Camera>{list[1] with {Selected=false},list[0]};
        var merged=Merge(old,list);
        if(merged[0].Id!="b"||merged[0].Selected||merged[1].Id!="a")throw new Exception("Order or selection lost");
        if(Merge(old,new(){list[0]}).Count!=1)throw new Exception("Removal failed");
        var prefs=new Preferences{Origin=Normalize("portal.example"),Port=8554};
        if(Stream(prefs,list[0]).AbsoluteUri!="rtsp://portal.example:8554/front")throw new Exception("RTSP address mismatch");
        try{Parse(sample.Replace("\"id\":\"b\"","\"id\":\"a\""));throw new Exception("Duplicate accepted");}catch(InvalidDataException){}
        try{Normalize("http://portal.example");throw new Exception("HTTP accepted");}catch(ArgumentException){}
    }
}
